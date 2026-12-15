import json
import threading
import time
import uuid
from pathlib import Path

from .models import TaskStatus, WorkflowTask
from .workflow import get_workflow
from .script_analyzer import HindiScriptAnalyzer
from .voiceover import calculate_sha256, verify_voiceover


class TaskEngine:
    def __init__(self, state_file="data/task_state.json"):
        self.state_file = Path(state_file)
        self.state_file.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self.tasks = []
        self._paused = False
        self.project_store = None
        self.script_analyzer = HindiScriptAnalyzer()
        self._load()

    def _save(self):
        data = [
            {
                "task_id": t.task_id,
                "project_id": t.project_id,
                "status": t.status.value,
                "current_step": t.current_step,
                "artifacts": t.artifacts,
                "cancel_requested": t.cancel_requested,
            }
            for t in self.tasks
        ]
        temporary = self.state_file.with_suffix(self.state_file.suffix + ".tmp")
        temporary.write_text(
            json.dumps(data, ensure_ascii=False, indent=2),
            encoding="utf-8",
        )
        temporary.replace(self.state_file)

    def _load(self):
        if not self.state_file.exists():
            return
        try:
            data = json.loads(self.state_file.read_text(encoding="utf-8"))
            for item in data:
                status = TaskStatus(item["status"])
                if status in (TaskStatus.RUNNING, TaskStatus.PAUSED):
                    status = TaskStatus.QUEUED
                self.tasks.append(
                    WorkflowTask(
                        task_id=item["task_id"],
                        project_id=item["project_id"],
                        status=status,
                        current_step=item["current_step"],
                        artifacts=item.get("artifacts", []),
                        cancel_requested=item.get("cancel_requested", False),
                    )
                )
        except (ValueError, KeyError, TypeError, json.JSONDecodeError):
            self.tasks = []

    def enqueue(self, project_id):
        with self._lock:
            task = WorkflowTask(
                task_id=str(uuid.uuid4()),
                project_id=project_id,
            )
            self.tasks.append(task)
            self._save()
            return task

    def next_task(self):
        with self._lock:
            return next(
                (t for t in self.tasks if t.status == TaskStatus.QUEUED),
                None,
            )

    def pause(self):
        with self._lock:
            self._paused = True

    def resume(self):
        with self._lock:
            self._paused = False

    def cancel(self, task_id):
        with self._lock:
            task = next((t for t in self.tasks if t.task_id == task_id), None)
            if task is None or task.status in (
                TaskStatus.COMPLETED, TaskStatus.FAILED, TaskStatus.CANCELLED
            ):
                return False
            task.cancel_requested = True
            task.status = TaskStatus.CANCELLED
            self._save()
            return True

    def complete_user_step(self, task_id, artifact=None):
        """Advance a user-gated step only with a verified result artifact."""
        if not isinstance(artifact, dict) or not artifact:
            return False
        with self._lock:
            task = next((t for t in self.tasks if t.task_id == task_id), None)
            if task is None or task.status != TaskStatus.WAITING_USER:
                return False
            steps = get_workflow()
            if task.current_step >= len(steps) or not steps[task.current_step].requires_user:
                return False
            task.artifacts.append({
                "step": steps[task.current_step].name,
                "verified_result": artifact,
            })
            task.current_step += 1
            task.status = TaskStatus.QUEUED
            self._save()
            return True

    def _execute_step(self, task, step):
        if step.name == "validate_project":
            if self.project_store is None:
                raise RuntimeError("ProjectStore उपलब्ध नहीं है।")
            project = self.project_store.load(task.project_id)
            if project is None:
                raise ValueError("Project नहीं मिला।")
            if not project.script.strip():
                raise ValueError("Hindi script खाली है।")
            if not project.voiceover_path:
                raise ValueError("Original voiceover जोड़ें।")
            if not verify_voiceover(
                project.voiceover_path,
                project.voiceover_sha256,
            ):
                raise ValueError("Voiceover बदल गया है या verification failed है।")
            task.artifacts.append({
                "step": step.name,
                "voiceover_verified": True,
            })

        elif step.name == "organize_assets":
            if self.project_store is None:
                raise RuntimeError("ProjectStore उपलब्ध नहीं है।")
            project = self.project_store.load(task.project_id)
            if project is None or not project.scenes:
                raise ValueError("Project scenes उपलब्ध नहीं हैं।")

            project_root = self.project_store.root / task.project_id
            image_manifest_path = project_root / "meta_ai_images.json"
            clip_manifest_path = project_root / "google_flow_clips.json"
            if not image_manifest_path.is_file() or not clip_manifest_path.is_file():
                raise ValueError("Meta AI images या Google Flow clips manifest नहीं मिला।")
            image_manifest = json.loads(image_manifest_path.read_text(encoding="utf-8"))
            clip_manifest = json.loads(clip_manifest_path.read_text(encoding="utf-8"))
            images = image_manifest.get("images", [])
            clips = clip_manifest.get("clips", [])
            expected_numbers = list(range(1, len(project.scenes) + 1))
            if (
                image_manifest.get("project_id") != task.project_id
                or clip_manifest.get("project_id") != task.project_id
                or [item.get("scene_number") for item in images] != expected_numbers
                or [item.get("scene_number") for item in clips] != expected_numbers
            ):
                raise ValueError("सभी Scene images और clips क्रम से import होना जरूरी है।")

            scene_assets = []
            for number, scene in enumerate(project.scenes, start=1):
                image_item = images[number - 1]
                clip_item = clips[number - 1]
                image_path = project_root / image_item["file"]
                clip_path = project_root / clip_item["file"]
                if (
                    not image_path.is_file()
                    or image_path.stat().st_size <= 0
                    or calculate_sha256(image_path) != image_item.get("sha256")
                ):
                    raise ValueError(f"Scene {number} की image verification failed है।")
                if (
                    not clip_path.is_file()
                    or clip_path.stat().st_size <= 0
                    or calculate_sha256(clip_path) != clip_item.get("sha256")
                ):
                    raise ValueError(f"Scene {number} की clip verification failed है।")
                scene_assets.append({
                    "scene_number": number,
                    "script_text": scene.text,
                    "image_file": str(image_path),
                    "image_sha256": image_item["sha256"],
                    "clip_file": str(clip_path),
                    "clip_sha256": clip_item["sha256"],
                })

            if not verify_voiceover(project.voiceover_path, project.voiceover_sha256):
                raise ValueError("Original voiceover verification failed है।")
            export_dir = self.state_file.parent / "exports"
            export_dir.mkdir(parents=True, exist_ok=True)
            handoff_path = export_dir / f"{task.project_id}_vn_handoff.json"
            handoff = {
                "project_id": task.project_id,
                "voiceover_file": project.voiceover_path,
                "voiceover_sha256": project.voiceover_sha256,
                "scene_count": len(scene_assets),
                "scenes": scene_assets,
                "target_editor": "VN Editor",
                "ready_for_vn_editing": True,
            }
            temporary = handoff_path.with_suffix(".json.tmp")
            temporary.write_text(
                json.dumps(handoff, ensure_ascii=False, indent=2),
                encoding="utf-8",
            )
            temporary.replace(handoff_path)
            task.artifacts.append({
                "step": step.name,
                "vn_handoff_file": str(handoff_path),
                "scene_count": len(scene_assets),
            })

        elif step.name == "verify_output":
            export_artifact = next(
                (
                    item for item in reversed(task.artifacts)
                    if isinstance(item, dict) and item.get("step") == "export_video"
                ),
                None,
            )
            verified = (
                export_artifact.get("verified_result", {})
                if export_artifact else {}
            )
            output_file = Path(verified.get("output_file", ""))
            expected_hash = verified.get("sha256")
            if (
                not output_file.is_file()
                or output_file.stat().st_size <= 0
                or not expected_hash
                or calculate_sha256(output_file) != expected_hash
            ):
                raise ValueError("Final MP4 मौजूद नहीं है या SHA-256 verification failed है।")
            task.artifacts.append({
                "step": step.name,
                "output_verified": True,
                "output_file": str(output_file),
                "sha256": expected_hash,
            })

        elif step.name == "analyze_script":
            if self.project_store is None:
                raise RuntimeError("ProjectStore उपलब्ध नहीं है।")
            project = self.project_store.load(task.project_id)
            if project is None:
                raise ValueError("Project नहीं मिला।")
            if not project.scenes:
                project.scenes = self.script_analyzer.analyze(project.script)
                self.project_store.save(project)
            task.artifacts.append({
                "step": step.name,
                "scene_count": len(project.scenes),
                "scenes": [
                    {"number": scene.number, "text": scene.text}
                    for scene in project.scenes
                ],
            })

    def run_next(self, project_id):
        with self._lock:
            # Preserve strict FIFO: do not skip an earlier queued project.
            task = self.next_task()
            if task is None or task.project_id != project_id:
                return None
            if task.cancel_requested:
                task.status = TaskStatus.CANCELLED
                self._save()
                return task
            task.status = TaskStatus.RUNNING
            self._save()

        steps = get_workflow()
        while task.current_step < len(steps):
            with self._lock:
                if task.cancel_requested or task.status == TaskStatus.CANCELLED:
                    task.status = TaskStatus.CANCELLED
                    self._save()
                    return task
                while self._paused and not task.cancel_requested:
                    task.status = TaskStatus.PAUSED
                    self._save()
                    self._lock.release()
                    try:
                        time.sleep(0.2)
                    finally:
                        self._lock.acquire()
                if task.cancel_requested or task.status == TaskStatus.CANCELLED:
                    task.status = TaskStatus.CANCELLED
                    self._save()
                    return task
                task.status = TaskStatus.RUNNING
                self._save()

            step = steps[task.current_step]
            if step.requires_user:
                with self._lock:
                    task.status = TaskStatus.WAITING_USER
                    self._save()
                return task

            try:
                self._execute_step(task, step)
                with self._lock:
                    task.current_step += 1
                    self._save()
            except Exception:
                with self._lock:
                    task.status = TaskStatus.FAILED
                    self._save()
                raise

        with self._lock:
            task.status = TaskStatus.COMPLETED
            self._save()
        return task

import json
import threading
import time
import uuid
from pathlib import Path

from .models import TaskStatus, WorkflowTask
from .workflow import get_workflow
from .script_analyzer import HindiScriptAnalyzer
from .voiceover import verify_voiceover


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
            task = next(
                (
                    t for t in self.tasks
                    if t.status == TaskStatus.QUEUED
                    and t.project_id == project_id
                ),
                None,
            )
            if task is None:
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

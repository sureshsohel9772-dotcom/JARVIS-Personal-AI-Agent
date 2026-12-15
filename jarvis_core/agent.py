from .planner import CommandPlanner
from .project_store import ProjectStore
from .task_engine import TaskEngine
from .models import Project, TaskStatus
from .script_analyzer import HindiScriptAnalyzer
from .voiceover import calculate_sha256, verify_voiceover
from .prompt_engine import build_prompt_package, save_chatgpt_handoff
from .google_flow import import_google_flow_clip as save_google_flow_clip
from .meta_ai import import_meta_ai_image as save_meta_ai_image
from pathlib import Path
import json


class JarvisAgent:
    def __init__(self, data_dir="data"):
        self.data_dir = Path(data_dir)
        self.projects = ProjectStore(self.data_dir / "projects")
        self.tasks = TaskEngine(self.data_dir / "task_state.json")
        self.tasks.project_store = self.projects
        self.tasks.script_analyzer = HindiScriptAnalyzer()
        self.planner = CommandPlanner()

    def create_project(self, project_id, script, voiceover_path=None):
        if not project_id or not isinstance(project_id, str) or not project_id.strip():
            raise ValueError("Project ID और Hindi script जरूरी हैं।")
        if not isinstance(script, str) or not script.strip():
            raise ValueError("Project ID और Hindi script जरूरी हैं।")

        voiceover_hash = calculate_sha256(voiceover_path) if voiceover_path else None
        scenes = HindiScriptAnalyzer().analyze(script)
        project = Project(
            project_id=project_id.strip(),
            script=script,
            voiceover_path=voiceover_path,
            voiceover_sha256=voiceover_hash,
            scenes=scenes,
        )
        self.projects.save(project)
        return project

    def start_youtube_workflow(self, project_id):
        project = self.projects.load(project_id)
        if project is None:
            raise ValueError("Project नहीं मिला।")
        if not project.voiceover_path:
            raise ValueError("Original voiceover जोड़ें।")
        if not verify_voiceover(project.voiceover_path, project.voiceover_sha256):
            raise ValueError("Voiceover बदल गया है या verification failed है।")
        return self.tasks.enqueue(project_id)

    def run_next_step(self, project_id):
        return self.tasks.run_next(project_id)

    def complete_user_step(self, task_id, verified_artifact):
        """Complete the current externally executed step and queue the next one."""
        return self.tasks.complete_user_step(task_id, artifact=verified_artifact)

    def import_meta_ai_image(self, project_id, scene_number, source_file):
        """Import one Meta AI scene image and advance only after all scenes verify."""
        project = self.projects.load(project_id)
        if project is None:
            raise ValueError("Project नहीं मिला।")
        result = save_meta_ai_image(
            project_id,
            scene_number,
            source_file,
            output_dir=self.data_dir / "projects",
        )

        manifest_path = (
            self.data_dir / "projects" / project_id / "meta_ai_images.json"
        )
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        images = manifest.get("images", [])
        expected = len(project.scenes)
        verified = (
            len(images) == expected
            and [item.get("scene_number") for item in images]
            == list(range(1, expected + 1))
        )
        if verified:
            for item in images:
                image_path = (
                    self.data_dir / "projects" / project_id / item["file"]
                )
                if (
                    not image_path.is_file()
                    or image_path.stat().st_size <= 0
                    or calculate_sha256(image_path) != item.get("sha256")
                ):
                    verified = False
                    break

        if verified:
            for task in self.tasks.tasks:
                if (
                    task.project_id == project_id
                    and task.status == TaskStatus.WAITING_USER
                    and task.current_step == 3
                ):
                    self.complete_user_step(
                        task.task_id,
                        {"verified_images": images, "scene_count": expected},
                    )
        return result

    def import_google_flow_clip(self, project_id, scene_number, source_file):
        """Import one downloaded Flow clip and complete the Flow step after all scenes verify."""
        project = self.projects.load(project_id)
        if project is None:
            raise ValueError("Project नहीं मिला।")
        result = save_google_flow_clip(
            project_id,
            scene_number,
            source_file,
            output_dir=self.data_dir / "projects",
        )

        manifest_path = (
            self.data_dir / "projects" / project_id / "google_flow_clips.json"
        )
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        clips = manifest.get("clips", [])
        expected = len(project.scenes)
        verified = (
            len(clips) == expected
            and [item.get("scene_number") for item in clips]
            == list(range(1, expected + 1))
        )
        if verified:
            for item in clips:
                clip_path = (
                    self.data_dir / "projects" / project_id / item["file"]
                )
                if (
                    not clip_path.is_file()
                    or clip_path.stat().st_size <= 0
                    or calculate_sha256(clip_path) != item.get("sha256")
                ):
                    verified = False
                    break

        if verified:
            for task in self.tasks.tasks:
                if (
                    task.project_id == project_id
                    and task.status == TaskStatus.WAITING_USER
                    and task.current_step == 4
                ):
                    self.complete_user_step(
                        task.task_id,
                        {"verified_clips": clips, "scene_count": expected},
                    )
        return result

    def pause(self):
        self.tasks.pause()

    def resume(self):
        self.tasks.resume()

    def cancel(self, task_id):
        return self.tasks.cancel(task_id)

    def analyze_project_script(self, project_id):
        project = self.projects.load(project_id)
        if project is None:
            raise ValueError("Project नहीं मिला।")
        project.scenes = HindiScriptAnalyzer().analyze(project.script)
        self.projects.save(project)
        return project.scenes

    def create_prompt_package(self, project_id):
        project = self.projects.load(project_id)
        if project is None:
            raise ValueError("Project नहीं मिला।")
        if not project.scenes:
            project.scenes = HindiScriptAnalyzer().analyze(project.script)
        package = build_prompt_package(project.scenes)
        project.prompt_package = package
        self.projects.save(project)
        return package

    def export_chatgpt_requests(self, project_id, scene_number=None):
        """Export exactly the next pending scene, never a later scene."""
        project = self.projects.load(project_id)
        if project is None:
            raise ValueError("Project नहीं मिला।")
        if not project.prompt_package:
            self.create_prompt_package(project_id)
            project = self.projects.load(project_id)

        scenes = project.prompt_package.get("scenes", [])
        next_scene = next(
            (s for s in scenes if not s.get("final_prompts_saved", False)),
            None,
        )
        if next_scene is None:
            raise ValueError("इस Project में कोई pending Scene नहीं बचा है।")
        if (
            scene_number is not None
            and scene_number != next_scene["scene_number"]
        ):
            raise ValueError(
                f"पहले Scene {next_scene['scene_number']} पूरा करें।"
            )

        number = next_scene["scene_number"]
        path = (
            self.data_dir / "exports" / project_id
            / f"scene_{number:04d}_chatgpt.md"
        )
        return save_chatgpt_handoff(
            project.prompt_package,
            path,
            scene_number=number,
        )

    def save_final_prompts(self, project_id, scene_number,
                           image_prompt, animation_prompt):
        project = self.projects.load(project_id)
        if project is None or not project.prompt_package:
            raise ValueError("Prompt package नहीं मिला।")
        if not isinstance(image_prompt, str) or not image_prompt.strip():
            raise ValueError("Image prompt जरूरी है।")
        if not isinstance(animation_prompt, str) or not animation_prompt.strip():
            raise ValueError("Animation prompt जरूरी है।")

        scenes = project.prompt_package["scenes"]
        next_scene = next(
            (s for s in scenes if not s.get("final_prompts_saved", False)),
            None,
        )
        if next_scene is None:
            raise ValueError("सभी Scenes के final prompts पहले ही save हो चुके हैं।")
        if scene_number != next_scene["scene_number"]:
            raise ValueError(f"पहले Scene {next_scene['scene_number']} पूरा करें।")

        target = next_scene
        target["image_prompt"] = image_prompt.strip()
        target["animation_prompt"] = animation_prompt.strip()
        target["final_prompts_saved"] = True

        all_saved = all(
            item.get("final_prompts_saved", False) for item in scenes
        )
        project.prompt_package["status"] = (
            "COMPLETED" if all_saved else "IN_PROGRESS"
        )
        project.prompt_package["next_scene_number"] = next(
            (
                item["scene_number"] for item in scenes
                if not item.get("final_prompts_saved", False)
            ),
            None,
        )
        self.projects.save(project)

        if all_saved:
            for task in self.tasks.tasks:
                if (
                    task.project_id == project_id
                    and task.status == TaskStatus.WAITING_USER
                    and task.current_step == 2
                ):
                    self.tasks.complete_user_step(
                        task.task_id,
                        artifact={
                            "scene_count": len(scenes),
                            "all_scene_prompts_saved": True,
                        },
                    )
        return target

    def import_final_prompts(self, project_id, json_file):
        project = self.projects.load(project_id)
        if project is None or not project.prompt_package:
            raise ValueError("पहले prompt package बनाएं।")
        data = json.loads(Path(json_file).read_text(encoding="utf-8"))
        if not isinstance(data, dict) or data.get("project_id") != project_id:
            raise ValueError("यह दूसरे Project की file है।")
        updates = data.get("scenes", [])
        if not isinstance(updates, list) or len(updates) != 1:
            raise ValueError("एक बार में केवल एक Scene का prompt JSON import करें।")

        item = updates[0]
        if not isinstance(item, dict):
            raise ValueError("Scene data गलत है।")
        number = item.get("scene_number")
        image = item.get("image_prompt", "")
        animation = item.get("animation_prompt", "")
        if not isinstance(image, str) or not image.strip():
            raise ValueError("Image prompt खाली है।")
        if not isinstance(animation, str) or not animation.strip():
            raise ValueError("Animation prompt खाली है।")

        self.save_final_prompts(project_id, number, image, animation)
        return {"ok": True, "imported_scene_count": 1, "scene_number": number}

    def handle_command(
        self,
        command,
        *,
        project_id=None,
        script=None,
        voiceover_path=None,
        task_id=None,
        json_file=None,
    ):
        plan = self.planner.plan(command)
        if plan.requires_clarification:
            return {
                "ok": False,
                "intent": plan.intent,
                "message": plan.message,
            }

        project_id = project_id or plan.entities.get("project_id")

        try:
            if plan.intent == "pause":
                self.pause()
                return {"ok": True, "message": "काम रोक दिया गया है।"}

            if plan.intent == "resume":
                self.resume()
                return {"ok": True, "message": "काम फिर शुरू हो गया है।"}

            if plan.intent == "status":
                return {
                    "ok": True,
                    "tasks": [
                        {
                            "task_id": task.task_id,
                            "project_id": task.project_id,
                            "status": task.status.value,
                            "current_step": task.current_step,
                        }
                        for task in self.tasks.tasks
                    ],
                }

            if plan.intent == "help":
                return {
                    "ok": True,
                    "message": (
                        "मैं Project बना सकता हूँ, YouTube Workflow "
                        "शुरू कर सकता हूँ, काम रोक सकता हूँ, फिर शुरू "
                        "कर सकता हूँ और स्थिति बता सकता हूँ।"
                    ),
                }

            if plan.intent == "cancel":
                if not task_id:
                    return {
                        "ok": False,
                        "message": "रद्द करने के लिए Task ID दें।",
                    }
                return {"ok": self.cancel(task_id)}

            if plan.intent == "create_project":
                if not project_id or not script or not voiceover_path:
                    return {
                        "ok": False,
                        "message": "Project ID, Hindi Script और Original Voiceover दें।",
                    }
                project = self.create_project(project_id, script, voiceover_path)
                return {
                    "ok": True,
                    "project_id": project.project_id,
                    "scene_count": len(project.scenes),
                }

            if plan.intent == "create_prompt_package":
                package = self.create_prompt_package(project_id)
                return {
                    "ok": True,
                    "project_id": project_id,
                    "scene_count": package["scene_count"],
                    "status": package["status"],
                    "next_scene_number": package["next_scene_number"],
                }

            if plan.intent == "export_chatgpt_requests":
                path = self.export_chatgpt_requests(project_id)
                return {"ok": True, "export_path": str(path)}

            if plan.intent == "import_final_prompts":
                if not json_file:
                    return {
                        "ok": False,
                        "message": "एक Scene की JSON file का path दें।",
                    }
                return self.import_final_prompts(project_id, json_file)

            if plan.intent == "start_youtube_workflow":
                if not project_id:
                    return {"ok": False, "message": "Project ID दें।"}
                task = self.start_youtube_workflow(project_id)
                return {"ok": True, "task_id": task.task_id}

            return {
                "ok": False,
                "message": "यह आदेश अभी समर्थित नहीं है।",
            }

        except (ValueError, OSError) as exc:
            return {"ok": False, "message": str(exc)}

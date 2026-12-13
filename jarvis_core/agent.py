from .planner import CommandPlanner
from .project_store import ProjectStore
from .task_engine import TaskEngine
from .models import Project
from .script_analyzer import HindiScriptAnalyzer
from .voiceover import calculate_sha256, verify_voiceover


class JarvisAgent:
    def __init__(self, data_dir="data"):
        self.projects = ProjectStore(f"{data_dir}/projects")
        self.tasks = TaskEngine(f"{data_dir}/task_state.json")
        self.tasks.project_store = self.projects
        self.tasks.script_analyzer = HindiScriptAnalyzer()
        self.planner = CommandPlanner()

    def create_project(self, project_id, script, voiceover_path=None):
        if not project_id or not isinstance(script, str) or not script.strip():
            raise ValueError("Project ID और Hindi script जरूरी हैं।")

        voiceover_hash = None
        if voiceover_path:
            voiceover_hash = calculate_sha256(voiceover_path)

        scenes = HindiScriptAnalyzer().analyze(script)
        project = Project(
            project_id=project_id,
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

    def pause(self):
        self.tasks.pause()

    def resume(self):
        self.tasks.resume()

    def cancel(self, task_id):
        return self.tasks.cancel(task_id)

    def handle_command(
        self,
        command,
        *,
        project_id=None,
        script=None,
        voiceover_path=None,
        task_id=None,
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
                        "शुरू कर सकता हूँ, काम रोक सकता हूँ, "
                        "फिर शुरू कर सकता हूँ और स्थिति बता सकता हूँ।"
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

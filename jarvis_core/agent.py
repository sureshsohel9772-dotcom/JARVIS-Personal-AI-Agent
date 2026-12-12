from .project_store import ProjectStore
from .task_engine import TaskEngine
from .models import Project
from .voiceover import calculate_sha256, verify_voiceover


class JarvisAgent:
    def __init__(self, data_dir="data"):
        self.projects = ProjectStore(f"{data_dir}/projects")
        self.tasks = TaskEngine(f"{data_dir}/task_state.json")

    def create_project(self, project_id, script, voiceover_path=None):
        if not project_id or not script.strip():
            raise ValueError("Project ID और Hindi script जरूरी हैं।")

        voiceover_hash = None

        if voiceover_path:
            voiceover_hash = calculate_sha256(voiceover_path)

        project = Project(
            project_id=project_id,
            script=script,
            voiceover_path=voiceover_path,
            voiceover_sha256=voiceover_hash,
        )

        self.projects.save(project)
        return project

    def start_youtube_workflow(self, project_id):
        project = self.projects.load(project_id)

        if project is None:
            raise ValueError("Project नहीं मिला।")

        if not project.voiceover_path:
            raise ValueError("Original voiceover जोड़ें।")

        if not verify_voiceover(
            project.voiceover_path,
            project.voiceover_sha256,
        ):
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

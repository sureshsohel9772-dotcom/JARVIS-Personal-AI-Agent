import json
import re
from pathlib import Path
from typing import Optional

from .models import Project
from .script_analyzer import ScriptScene


_PROJECT_ID_PATTERN = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_-]{0,79}$")


class ProjectStore:
    def __init__(self, root="data/projects"):
        self.root = Path(root)
        self.root.mkdir(parents=True, exist_ok=True)

    def _project_path(self, project_id):
        if not isinstance(project_id, str) or not _PROJECT_ID_PATTERN.fullmatch(project_id):
            raise ValueError(
                "Project ID में केवल English अक्षर, अंक, underscore और hyphen इस्तेमाल करें।"
            )
        return self.root / f"{project_id}.json"

    def save(self, project: Project):
        path = self._project_path(project.project_id)
        data = {
            "project_id": project.project_id,
            "script": project.script,
            "voiceover_path": project.voiceover_path,
            "voiceover_sha256": project.voiceover_sha256,
            "prompt_package": project.prompt_package,
            "scenes": [
                {"number": scene.number, "text": scene.text}
                for scene in project.scenes
            ],
        }
        temporary = path.with_suffix(path.suffix + ".tmp")
        temporary.write_text(
            json.dumps(data, ensure_ascii=False, indent=2),
            encoding="utf-8",
        )
        temporary.replace(path)
        return path

    def load(self, project_id: str) -> Optional[Project]:
        path = self._project_path(project_id)
        if not path.exists():
            return None

        data = json.loads(path.read_text(encoding="utf-8"))
        if not isinstance(data, dict):
            raise ValueError("Project file का format गलत है।")
        scenes = [
            ScriptScene(number=item["number"], text=item["text"])
            for item in data.pop("scenes", [])
        ]
        return Project(**data, scenes=scenes)

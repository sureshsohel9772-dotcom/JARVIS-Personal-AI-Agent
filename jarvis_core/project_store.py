import json
from pathlib import Path
from typing import Optional

from .models import Project
from .script_analyzer import ScriptScene


class ProjectStore:
    def __init__(self, root="data/projects"):
        self.root = Path(root)
        self.root.mkdir(parents=True, exist_ok=True)

    def save(self, project: Project):
        path = self.root / f"{project.project_id}.json"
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
        path.write_text(
            json.dumps(data, ensure_ascii=False, indent=2),
            encoding="utf-8",
        )
        return path

    def load(self, project_id: str) -> Optional[Project]:
        path = self.root / f"{project_id}.json"
        if not path.exists():
            return None

        data = json.loads(path.read_text(encoding="utf-8"))
        scenes = [
            ScriptScene(number=item["number"], text=item["text"])
            for item in data.pop("scenes", [])
        ]
        return Project(**data, scenes=scenes)

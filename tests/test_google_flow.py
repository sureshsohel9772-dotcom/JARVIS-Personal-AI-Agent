import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from jarvis_core.models import Project
from jarvis_core.google_flow import (
    GOOGLE_FLOW_PACKAGE,
    export_google_flow_handoff,
    launch_google_flow,
)


class GoogleFlowTests(unittest.TestCase):
    def test_export_requires_final_prompts(self):
        project = Project(
            project_id="demo",
            script="Hindi script",
            prompt_package={"scenes": [{
                "scene_number": 1,
                "image_prompt": "image",
                "animation_prompt": "",
                "final_prompts_saved": False,
            }]},
        )
        with tempfile.TemporaryDirectory() as folder:
            with self.assertRaises(ValueError):
                export_google_flow_handoff(project, folder)

    def test_export_creates_scene_handoff(self):
        project = Project(
            project_id="demo",
            script="Hindi script",
            prompt_package={"scenes": [{
                "scene_number": 1,
                "image_prompt": "IMAGE PROMPT",
                "animation_prompt": "ANIMATION PROMPT",
                "final_prompts_saved": True,
            }]},
        )
        with tempfile.TemporaryDirectory() as folder:
            path = export_google_flow_handoff(project, folder)
            content = Path(path).read_text(encoding="utf-8")
            self.assertIn("IMAGE PROMPT", content)
            self.assertIn("ANIMATION PROMPT", content)
            self.assertIn("labs.google/fx/tools/flow", content)

    @patch("jarvis_core.google_flow.subprocess.run")
    def test_android_launch_uses_google_flow_package_launcher(self, mocked_run):
        mocked_run.return_value.returncode = 0
        mocked_run.return_value.stdout = "Starting: Intent"
        mocked_run.return_value.stderr = ""
        result = launch_google_flow()
        self.assertTrue(result["launched"])
        self.assertEqual(result["package"], GOOGLE_FLOW_PACKAGE)
        args = mocked_run.call_args.args[0]
        self.assertIn("android.intent.action.MAIN", args)
        self.assertIn(GOOGLE_FLOW_PACKAGE, args)
        self.assertNotIn("-n", args)


if __name__ == "__main__":
    unittest.main()

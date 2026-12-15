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

    def test_export_does_not_impose_a_clip_duration_setting(self):
        project = Project(
            project_id="demo",
            script="Hindi script",
            prompt_package={"scenes": [{
                "scene_number": 1,
                "image_prompt": "IMAGE",
                "animation_prompt": "ANIMATION",
                "final_prompts_saved": True,
            }]},
        )
        with tempfile.TemporaryDirectory() as folder:
            path = export_google_flow_handoff(project, folder)
            content = Path(path).read_text(encoding="utf-8")
            self.assertIn("default settings", content)
            self.assertNotIn("केवल 4, 6 या 8 सेकंड", content)

    def test_import_saves_clip_and_sha256_in_scene_order(self):
        from jarvis_core.google_flow import import_google_flow_clip
        import hashlib
        with tempfile.TemporaryDirectory() as folder:
            source = Path(folder) / "flow-download.mp4"
            source.write_bytes(b"fake-video-content")
            result = import_google_flow_clip("demo", 1, source, folder)
            self.assertTrue(result["saved"])
            self.assertFalse(result["duration_verified"])
            saved = Path(result["path"])
            self.assertTrue(saved.is_file())
            self.assertEqual(
                result["sha256"],
                hashlib.sha256(b"fake-video-content").hexdigest(),
            )
            with self.assertRaises(ValueError):
                import_google_flow_clip("demo", 3, source, folder)

    @patch("jarvis_core.google_flow.subprocess.run")
    def test_android_launch_falls_back_to_official_flow_web_app_when_native_missing(self, mocked_run):
        native = type("Result", (), {"returncode": 1, "stdout": "", "stderr": "package missing"})()
        browser = type("Result", (), {"returncode": 0, "stdout": "Starting Flow URL", "stderr": ""})()
        mocked_run.side_effect = [native, browser]

        result = launch_google_flow()

        self.assertTrue(result["launched"])
        self.assertTrue(result["browser_fallback"])
        self.assertEqual(result["launch_mode"], "chrome_fallback")
        fallback_args = mocked_run.call_args_list[1].args[0]
        self.assertIn("android.intent.action.VIEW", fallback_args)
        self.assertIn("https://labs.google/fx/tools/flow", fallback_args)
        self.assertIn("com.android.chrome", fallback_args)

    @patch("jarvis_core.google_flow.subprocess.run")
    def test_android_launch_uses_google_flow_package_launcher(self, mocked_run):
        mocked_run.return_value.returncode = 0
        mocked_run.return_value.stdout = "Starting: Intent"
        mocked_run.return_value.stderr = ""
        result = launch_google_flow()
        self.assertTrue(result["launched"])
        self.assertEqual(result["package"], GOOGLE_FLOW_PACKAGE)
        self.assertEqual(result["launch_mode"], "native_app")
        self.assertFalse(result["browser_fallback"])
        args = mocked_run.call_args.args[0]
        self.assertIn("android.intent.action.MAIN", args)
        self.assertIn(GOOGLE_FLOW_PACKAGE, args)
        self.assertNotIn("-n", args)


if __name__ == "__main__":
    unittest.main()

import json
import tempfile
import threading
import time
import unittest
from pathlib import Path

from jarvis_core.agent import JarvisAgent
from jarvis_core.models import Project, TaskStatus
from jarvis_core.project_store import ProjectStore
from jarvis_core.script_analyzer import ScriptScene
from jarvis_core.task_engine import TaskEngine


class TestHindiScriptIntegration(unittest.TestCase):

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.data_dir = Path(self.temp.name)
        self.audio = self.data_dir / "voiceover.mp3"
        self.audio.write_bytes(b"original hindi voiceover audio bytes")

    def tearDown(self):
        self.temp.cleanup()

    def test_create_project_splits_script_into_ordered_scenes_without_altering_original(self):
        exact_script = (
            "सूर्य हमारे सौर मंडल का केंद्र है।\n\n"
            "पृथ्वी इसके चारों ओर घूमती है। यह जीवन का आधार है!"
        )
        agent = JarvisAgent(str(self.data_dir))
        project = agent.create_project("solar-01", exact_script, str(self.audio))

        self.assertEqual(project.script, exact_script)
        self.assertEqual(len(project.scenes), 3)
        self.assertEqual([scene.number for scene in project.scenes], [1, 2, 3])
        self.assertEqual(
            [scene.text for scene in project.scenes],
            [
                "सूर्य हमारे सौर मंडल का केंद्र है।",
                "पृथ्वी इसके चारों ओर घूमती है।",
                "यह जीवन का आधार है!",
            ],
        )

    def test_project_store_persists_and_loads_scenes_and_supports_legacy_json(self):
        store = ProjectStore(self.data_dir / "projects")
        exact_script = "पहला दृश्य।\n\nदूसरा दृश्य।"
        scenes = [
            ScriptScene(number=1, text="पहला दृश्य।"),
            ScriptScene(number=2, text="दूसरा दृश्य।"),
        ]
        project = Project(
            project_id="persist-01",
            script=exact_script,
            voiceover_path=str(self.audio),
            voiceover_sha256="abc123",
            scenes=scenes,
        )

        saved_path = store.save(project)
        raw = json.loads(saved_path.read_text(encoding="utf-8"))
        self.assertEqual(
            raw["scenes"],
            [
                {"number": 1, "text": "पहला दृश्य।"},
                {"number": 2, "text": "दूसरा दृश्य।"},
            ],
        )

        loaded = store.load("persist-01")
        self.assertIsNotNone(loaded)
        self.assertEqual(loaded.script, exact_script)
        self.assertEqual(loaded.scenes, scenes)

        # Legacy JSON file without "scenes" key still loads cleanly
        legacy_path = self.data_dir / "projects" / "legacy-01.json"
        legacy_path.write_text(
            json.dumps(
                {
                    "project_id": "legacy-01",
                    "script": "पुरानी स्क्रिप्ट।",
                    "voiceover_path": str(self.audio),
                    "voiceover_sha256": "deadbeef",
                },
                ensure_ascii=False,
            ),
            encoding="utf-8",
        )
        legacy_loaded = store.load("legacy-01")
        self.assertEqual(legacy_loaded.scenes, [])

    def test_youtube_workflow_analyze_script_step_populates_scenes_and_waits_before_prompts(self):
        exact_script = "दृश्य एक की लाइन। दृश्य दो की लाइन।"
        agent = JarvisAgent(str(self.data_dir))
        created = agent.create_project("yt-01", exact_script, str(self.audio))

        # Simulate a legacy stored project whose scenes were initially empty
        created.scenes = []
        agent.projects.save(created)
        self.assertEqual(agent.projects.load("yt-01").scenes, [])

        task = agent.start_youtube_workflow("yt-01")
        result_task = agent.run_next_step("yt-01")

        # Runs validate_project (step 0) and analyze_script (step 1), then waits at create_prompts (step 2)
        self.assertEqual(result_task.task_id, task.task_id)
        self.assertEqual(result_task.status, TaskStatus.WAITING_USER)
        self.assertEqual(result_task.current_step, 2)

        updated_project = agent.projects.load("yt-01")
        self.assertEqual(updated_project.script, exact_script)
        self.assertEqual(
            updated_project.scenes,
            [
                ScriptScene(number=1, text="दृश्य एक की लाइन।"),
                ScriptScene(number=2, text="दृश्य दो की लाइन।"),
            ],
        )

        analyze_artifacts = [
            item
            for item in result_task.artifacts
            if isinstance(item, dict) and item.get("step") == "analyze_script"
        ]
        self.assertEqual(len(analyze_artifacts), 1)
        self.assertEqual(analyze_artifacts[0]["scene_count"], 2)
        self.assertEqual(analyze_artifacts[0]["scenes"][0]["text"], "दृश्य एक की लाइन।")

    def test_voiceover_tampering_blocks_workflow_and_fails_validate_step(self):
        agent = JarvisAgent(str(self.data_dir))
        agent.create_project("tamper-01", "पहला सीन।", str(self.audio))

        # Tamper with voiceover file after project creation
        self.audio.write_bytes(b"modified voiceover audio")

        with self.assertRaises(ValueError):
            agent.start_youtube_workflow("tamper-01")

        # Re-hash valid file, enqueue, then tamper before running validate_project step
        self.audio.write_bytes(b"original hindi voiceover audio bytes")
        task = agent.start_youtube_workflow("tamper-01")
        self.audio.write_bytes(b"tampered after enqueue")

        with self.assertRaises(ValueError):
            agent.run_next_step("tamper-01")

        reloaded_engine = TaskEngine(self.data_dir / "task_state.json")
        failed = next(t for t in reloaded_engine.tasks if t.task_id == task.task_id)
        self.assertEqual(failed.status, TaskStatus.FAILED)

    def test_fifo_queue_pause_resume_cancel_and_restart_recovery_remain_intact(self):
        agent = JarvisAgent(str(self.data_dir))
        agent.create_project("p1", "सीन १। सीन २।", str(self.audio))
        agent.create_project("p2", "दूसरा प्रोजेक्ट सीन।", str(self.audio))

        t1 = agent.start_youtube_workflow("p1")
        t2 = agent.start_youtube_workflow("p2")

        # FIFO ordering: next queued task must be t1 (p1), so running p2 returns None
        self.assertEqual(agent.tasks.next_task().task_id, t1.task_id)
        self.assertIsNone(agent.run_next_step("p2"))

        # Pause then resume in background while running t1
        agent.pause()
        resumed_result = {}

        def runner():
            resumed_result["task"] = agent.run_next_step("p1")

        worker = threading.Thread(target=runner)
        worker.start()
        time.sleep(0.15)
        self.assertEqual(agent.tasks.tasks[0].status, TaskStatus.PAUSED)
        agent.resume()
        worker.join(timeout=3.0)
        self.assertEqual(resumed_result["task"].status, TaskStatus.WAITING_USER)
        self.assertEqual(resumed_result["task"].current_step, 2)

        # Cancel t2 and verify persistence
        self.assertTrue(agent.cancel(t2.task_id))
        self.assertEqual(agent.tasks.tasks[1].status, TaskStatus.CANCELLED)

        # Simulate restart recovery where a RUNNING task was persisted mid-run at step 1
        state_path = self.data_dir / "task_state.json"
        saved_tasks = json.loads(state_path.read_text(encoding="utf-8"))
        saved_tasks.append(
            {
                "task_id": "recovered-task",
                "project_id": "p1",
                "status": "RUNNING",
                "current_step": 1,
                "artifacts": [{"step": "validate_project", "voiceover_verified": True}],
            }
        )
        state_path.write_text(
            json.dumps(saved_tasks, ensure_ascii=False, indent=2),
            encoding="utf-8",
        )

        restarted_agent = JarvisAgent(str(self.data_dir))
        recovered = next(
            t for t in restarted_agent.tasks.tasks if t.task_id == "recovered-task"
        )
        self.assertEqual(recovered.status, TaskStatus.QUEUED)
        self.assertEqual(recovered.current_step, 1)

        completed_step2 = restarted_agent.run_next_step("p1")
        self.assertEqual(completed_step2.task_id, "recovered-task")
        self.assertEqual(completed_step2.current_step, 2)
        self.assertEqual(completed_step2.status, TaskStatus.WAITING_USER)
        self.assertEqual(len(restarted_agent.projects.load("p1").scenes), 2)

    def test_handle_command_create_project_includes_scene_count(self):
        agent = JarvisAgent(str(self.data_dir))
        result = agent.handle_command(
            "नया प्रोजेक्ट project cmd1",
            script="पहली लाइन। दूसरी लाइन।",
            voiceover_path=str(self.audio),
        )
        self.assertTrue(result["ok"])
        self.assertEqual(result["project_id"], "cmd1")
        self.assertEqual(result["scene_count"], 2)


if __name__ == "__main__":
    unittest.main()

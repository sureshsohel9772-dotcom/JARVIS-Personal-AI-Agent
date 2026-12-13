import tempfile
import unittest

from jarvis_core.agent import JarvisAgent
from jarvis_core.planner import CommandPlanner


class TestPromptCommands(unittest.TestCase):

    def test_planner_detects_prompt_command(self):
        plan = CommandPlanner().plan("prompts बनाओ project demo1")
        self.assertEqual(plan.intent, "create_prompt_package")
        self.assertEqual(plan.entities["project_id"], "demo1")

    def test_planner_requires_project_id(self):
        plan = CommandPlanner().plan("prompts बनाओ")
        self.assertTrue(plan.requires_clarification)

    def test_agent_creates_and_saves_prompt_package(self):
        with tempfile.TemporaryDirectory() as temp:
            agent = JarvisAgent(temp)
            agent.create_project(
                "demo1",
                "पहला दृश्य। दूसरा दृश्य।",
            )

            result = agent.handle_command(
                "prompts बनाओ project demo1"
            )

            self.assertTrue(result["ok"])
            self.assertEqual(result["project_id"], "demo1")
            self.assertGreater(result["scene_count"], 0)
            self.assertEqual(result["status"], "READY_FOR_CHATGPT")

            saved = agent.projects.load("demo1")
            self.assertTrue(saved.prompt_package["scenes"])


if __name__ == "__main__":
    unittest.main()

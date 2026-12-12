import unittest

from jarvis_core.planner import CommandPlanner


class TestCommandPlanner(unittest.TestCase):

    def setUp(self):
        self.planner = CommandPlanner()

    def test_pause_command(self):
        plan = self.planner.plan("काम रोक दो")
        self.assertEqual(plan.intent, "pause")

    def test_resume_command(self):
        plan = self.planner.plan("काम फिर शुरू करो")
        self.assertEqual(plan.intent, "resume")

    def test_help_command(self):
        plan = self.planner.plan("मदद")
        self.assertEqual(plan.intent, "help")

    def test_unknown_command(self):
        plan = self.planner.plan("कुछ अनजान आदेश")
        self.assertEqual(plan.intent, "unknown")
        self.assertTrue(plan.requires_clarification)

    def test_project_id_required(self):
        plan = self.planner.plan("नया प्रोजेक्ट")
        self.assertTrue(plan.requires_clarification)

    def test_project_id_detected(self):
        plan = self.planner.plan("नया प्रोजेक्ट project demo1")
        self.assertEqual(plan.entities["project_id"], "demo1")


if __name__ == "__main__":
    unittest.main()

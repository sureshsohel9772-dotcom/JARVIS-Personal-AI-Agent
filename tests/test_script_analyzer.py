import unittest

from jarvis_core.script_analyzer import HindiScriptAnalyzer


class TestHindiScriptAnalyzer(unittest.TestCase):

    def setUp(self):
        self.analyzer = HindiScriptAnalyzer()

    def test_split_hindi_sentences(self):
        script = "पहला दृश्य। दूसरा दृश्य। तीसरा दृश्य।"

        scenes = self.analyzer.analyze(script)

        self.assertEqual(len(scenes), 3)
        self.assertEqual(scenes[0].text, "पहला दृश्य।")
        self.assertEqual(scenes[1].text, "दूसरा दृश्य।")
        self.assertEqual(scenes[2].text, "तीसरा दृश्य।")

    def test_scene_numbers_are_in_order(self):
        scenes = self.analyzer.analyze(
            "पहला दृश्य। दूसरा दृश्य।"
        )

        self.assertEqual(
            [scene.number for scene in scenes],
            [1, 2],
        )

    def test_original_hindi_text_is_preserved(self):
        script = "हमारा छोटा व्यवसाय सफल हो सकता है।"

        scenes = self.analyzer.analyze(script)

        self.assertEqual(scenes[0].text, script)

    def test_blank_lines_create_separate_scenes(self):
        script = "पहला दृश्य\n\nदूसरा दृश्य"

        scenes = self.analyzer.analyze(script)

        self.assertEqual(len(scenes), 2)

    def test_empty_script_raises_error(self):
        with self.assertRaises(ValueError):
            self.analyzer.analyze("")

    def test_invalid_input_raises_error(self):
        with self.assertRaises(ValueError):
            self.analyzer.analyze(None)


if __name__ == "__main__":
    unittest.main()
  


"""Hindi script analyzer for JARVIS.

Splits the user's original script into ordered scenes.
Never rewrites or generates script content.
"""

from dataclasses import dataclass
import re


@dataclass(frozen=True)
class ScriptScene:
    number: int
    text: str


class HindiScriptAnalyzer:
    """Split an original Hindi script into scenes without rewriting it."""

    def analyze(self, script: str) -> list[ScriptScene]:
        if not isinstance(script, str) or not script.strip():
            raise ValueError("कृपया Hindi script दें।")

        # Blank lines always mark a new scene.
        paragraphs = re.split(r"\n\s*\n+", script.strip())

        scenes = []

        for paragraph in paragraphs:
            paragraph = paragraph.strip()
            if not paragraph:
                continue

            # Split sentences while preserving punctuation.
            sentences = re.split(
                r"(?<=[।!?])\s+",
                paragraph,
            )

            for sentence in sentences:
                sentence = sentence.strip()
                if sentence:
                    scenes.append(
                        ScriptScene(
                            number=len(scenes) + 1,
                            text=sentence,
                        )
                    )

        if not scenes:
            raise ValueError("Script से कोई Scene नहीं मिला।")

        return scenes

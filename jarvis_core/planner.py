"""Rule-based command planner for the JARVIS agent."""

from dataclasses import dataclass, field
import re


@dataclass
class AgentPlan:
    intent: str
    entities: dict = field(default_factory=dict)
    requires_clarification: bool = False
    message: str = ""


class CommandPlanner:
    """Convert Hindi or English user commands into structured plans."""

    COMMANDS = {
        "start_youtube_workflow": (
            "youtube workflow",
            "youtube video",
            "वीडियो बनाना शुरू",
            "यूट्यूब वीडियो",
            "वर्कफ़्लो शुरू",
        ),
        "create_project": (
            "create project",
            "new project",
            "नया प्रोजेक्ट",
            "प्रोजेक्ट बनाओ",
        ),
        "pause": ("pause", "रुको", "रोक दो", "पॉज"),
        "resume": ("resume", "continue", "फिर शुरू", "जारी रखो"),
        "cancel": ("cancel", "stop task", "रद्द करो", "कैंसिल"),
        "status": ("status", "स्थिति", "कितना काम हुआ"),
        "help": ("help", "मदद", "क्या कर सकते हो"),
    }

    def plan(self, command: str) -> AgentPlan:
        if not isinstance(command, str) or not command.strip():
            return AgentPlan(
                intent="unknown",
                requires_clarification=True,
                message="कृपया अपना आदेश लिखें।",
            )

        text = re.sub(r"\s+", " ", command.strip().lower())

        for intent, phrases in self.COMMANDS.items():
            if any(phrase in text for phrase in phrases):
                return self._build_plan(intent, text)

        return AgentPlan(
            intent="unknown",
            requires_clarification=True,
            message="आदेश स्पष्ट नहीं हुआ। कृपया दूसरा तरीका बताएं।",
        )

    def _build_plan(self, intent: str, text: str) -> AgentPlan:
        project_match = re.search(
            r"(?:\bproject\b|प्रोजेक्ट)\s*[:#-]?\s*(?!project\b)([a-zA-Z0-9_-]+)",
            text,
        )

        entities = {}
        if project_match:
            entities["project_id"] = project_match.group(1)

        if intent in ("start_youtube_workflow", "create_project"):
            if "project_id" not in entities:
                return AgentPlan(
                    intent=intent,
                    requires_clarification=True,
                    message="कृपया Project ID बताएं।",
                )

        return AgentPlan(
            intent=intent,
            entities=entities,
            message="आदेश समझ लिया गया है।",
        )

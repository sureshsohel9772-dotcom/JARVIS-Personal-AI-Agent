from dataclasses import dataclass


@dataclass(frozen=True)
class WorkflowStep:
    number: int
    name: str
    description: str
    requires_user: bool = False


YOUTUBE_WORKFLOW = (
    WorkflowStep(1, "validate_project", "जाँचें कि Hindi script और original voiceover उपलब्ध हैं।"),
    WorkflowStep(2, "analyze_script", "Script को scenes में बाँटने की तैयारी करें।"),
    WorkflowStep(3, "create_prompts", "ChatGPT से scene-specific image और animation prompts तैयार करें।", True),
    WorkflowStep(4, "generate_images", "Meta AI से images तैयार करें।", True),
    WorkflowStep(5, "generate_clips", "Google Flow से video clips तैयार करें।", True),
    WorkflowStep(6, "organize_assets", "Images, clips और voiceover व्यवस्थित करें।"),
    WorkflowStep(7, "edit_video", "VN Editor में video editing करें।", True),
    WorkflowStep(8, "export_video", "Final video export करें।", True),
    WorkflowStep(9, "verify_output", "Final MP4 की मौजूदगी और file integrity जाँचें।"),
)


def get_workflow():
    """Return the ordered YouTube production workflow."""
    return list(YOUTUBE_WORKFLOW)

"""Python-only Google Flow handoff and Android URL launcher."""

import subprocess
from pathlib import Path

GOOGLE_FLOW_URL = "https://labs.google/fx/tools/flow"


def export_google_flow_handoff(project, output_dir="data/exports"):
    package = project.prompt_package or {}
    scenes = package.get("scenes") or []

    if not scenes:
        raise ValueError("पहले ChatGPT Prompt Package बनाएं।")

    lines = [
        f"# Google Flow Handoff - {project.project_id}",
        "",
        f"Flow URL: {GOOGLE_FLOW_URL}",
        "",
        "हर scene के लिए संबंधित image upload करें और Animation Prompt इस्तेमाल करें।",
        "केवल 4, 6 या 8 सेकंड की अवधि रखें।",
        "",
    ]

    for scene in scenes:
        image = scene.get("image_prompt", "").strip()
        animation = scene.get("animation_prompt", "").strip()

        if not image or not animation or not scene.get("final_prompts_saved"):
            raise ValueError(
                f"Scene {scene.get('scene_number')} के final prompts अधूरे हैं।"
            )

        lines.extend([
            f"## Scene {scene['scene_number']}",
            "",
            "### Image Prompt",
            "",
            image,
            "",
            "### Animation Prompt",
            "",
            animation,
            "",
            "---",
            "",
        ])

    folder = Path(output_dir)
    folder.mkdir(parents=True, exist_ok=True)
    path = folder / f"{project.project_id}_google_flow.md"
    path.write_text("\n".join(lines), encoding="utf-8")
    return path


def launch_google_flow():
    """Ask Android to open Google Flow; never claims success without OS result."""
    try:
        result = subprocess.run(
            [
                "am", "start",
                "-a", "android.intent.action.VIEW",
                "-d", GOOGLE_FLOW_URL,
            ],
            capture_output=True,
            text=True,
            timeout=15,
            check=False,
        )
        return {
            "launched": result.returncode == 0,
            "detail": (result.stdout or result.stderr or "").strip(),
        }
    except (OSError, subprocess.TimeoutExpired) as exc:
        return {"launched": False, "detail": str(exc)}

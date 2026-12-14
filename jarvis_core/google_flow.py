"""Python-only Google Flow handoff and Android app launcher."""

import subprocess
from pathlib import Path

GOOGLE_FLOW_URL = "https://labs.google/fx/tools/flow"
GOOGLE_FLOW_PACKAGE = "com.google.android.apps.labs.whisk"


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
        image = scene.get("image_prompt")
        animation = scene.get("animation_prompt")
        if (
            not isinstance(image, str)
            or not image.strip()
            or not isinstance(animation, str)
            or not animation.strip()
            or not scene.get("final_prompts_saved")
        ):
            raise ValueError(
                f"Scene {scene.get('scene_number')} के final prompts अधूरे हैं।"
            )

        lines.extend([
            f"## Scene {scene['scene_number']}",
            "",
            "### Image Prompt",
            "",
            image.strip(),
            "",
            "### Animation Prompt",
            "",
            animation.strip(),
            "",
            "---",
            "",
        ])

    folder = Path(output_dir)
    folder.mkdir(parents=True, exist_ok=True)
    path = folder / f"{project.project_id}_google_flow.md"
    temporary = path.with_suffix(path.suffix + ".tmp")
    temporary.write_text("\n".join(lines), encoding="utf-8")
    temporary.replace(path)
    return path


def launch_google_flow():
    """Prefer the installed Google Flow app; use the official web app as fallback."""
    try:
        native = subprocess.run(
            [
                "am", "start",
                "-a", "android.intent.action.MAIN",
                "-c", "android.intent.category.LAUNCHER",
                "-p", GOOGLE_FLOW_PACKAGE,
            ],
            capture_output=True,
            text=True,
            timeout=15,
            check=False,
        )
        native_detail = (native.stdout or native.stderr).strip()
        if native.returncode == 0:
            return {
                "launched": True,
                "detail": native_detail,
                "package": GOOGLE_FLOW_PACKAGE,
                "launch_mode": "native_app",
                "browser_fallback": False,
            }

        fallback = subprocess.run(
            [
                "am", "start",
                "-a", "android.intent.action.VIEW",
                "-d", GOOGLE_FLOW_URL,
                "-p", "com.android.chrome",
            ],
            capture_output=True,
            text=True,
            timeout=15,
            check=False,
        )
        fallback_detail = (fallback.stdout or fallback.stderr).strip()
        return {
            "launched": fallback.returncode == 0,
            "detail": fallback_detail or native_detail,
            "package": GOOGLE_FLOW_PACKAGE,
            "launch_mode": "chrome_fallback",
            "browser_fallback": True,
        }
    except (OSError, subprocess.TimeoutExpired) as exc:
        return {
            "launched": False,
            "detail": str(exc),
            "package": GOOGLE_FLOW_PACKAGE,
            "launch_mode": "unavailable",
            "browser_fallback": False,
        }

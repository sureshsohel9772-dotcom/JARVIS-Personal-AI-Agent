"""Python-only Google Flow handoff and Android app launcher."""

import hashlib
import json
import os
import shutil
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
        "Google Flow की मौजूदा default settings रहने दें; duration selector न बदलें।",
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



def import_google_flow_clip(project_id, scene_number, source_file, output_dir="data/projects"):
    """Save a downloaded Flow clip into the project in strict scene order.

    Duration is deliberately not checked: Flow's current default setting is
    authoritative. The imported file is checked for existence, non-zero size,
    video extension, and SHA-256 integrity.
    """
    if not isinstance(project_id, str) or not project_id.strip():
        raise ValueError("Project ID जरूरी है।")
    if not isinstance(scene_number, int) or scene_number < 1:
        raise ValueError("Scene number 1 या उससे बड़ा होना चाहिए।")

    source = Path(source_file)
    if not source.is_file() or source.stat().st_size <= 0:
        raise ValueError("Downloaded clip file नहीं मिली या खाली है।")
    suffix = source.suffix.lower()
    if suffix not in {".mp4", ".mov", ".webm", ".m4v"}:
        raise ValueError("केवल MP4, MOV, WEBM या M4V video import करें।")

    project_root = Path(output_dir) / project_id
    clips_dir = project_root / "clips"
    clips_dir.mkdir(parents=True, exist_ok=True)
    manifest_path = project_root / "google_flow_clips.json"

    manifest = {"project_id": project_id, "clips": []}
    if manifest_path.exists():
        try:
            manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            raise ValueError("Google Flow clips manifest पढ़ा नहीं जा सका।") from exc
        if manifest.get("project_id") != project_id or not isinstance(manifest.get("clips"), list):
            raise ValueError("Google Flow clips manifest दूसरे Project का है या गलत है।")

    clips = manifest["clips"]
    expected_scene = len(clips) + 1
    if scene_number != expected_scene:
        raise ValueError(f"पहले Scene {expected_scene} का clip import करें।")
    if any(item.get("scene_number") == scene_number for item in clips):
        raise ValueError(f"Scene {scene_number} का clip पहले से मौजूद है।")

    target = clips_dir / f"scene_{scene_number:04d}{suffix}"
    if target.exists():
        raise ValueError(f"Scene {scene_number} की clip file पहले से मौजूद है।")

    temporary = target.with_suffix(target.suffix + ".tmp")
    shutil.copyfile(source, temporary)
    if temporary.stat().st_size <= 0:
        temporary.unlink(missing_ok=True)
        raise ValueError("Clip copy अधूरी या खाली है।")
    digest = hashlib.sha256()
    with temporary.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    sha256 = digest.hexdigest()
    os.replace(temporary, target)

    clips.append({
        "scene_number": scene_number,
        "file": str(target.relative_to(project_root)),
        "size_bytes": target.stat().st_size,
        "sha256": sha256,
    })
    manifest_tmp = manifest_path.with_suffix(".json.tmp")
    manifest_tmp.write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    os.replace(manifest_tmp, manifest_path)

    return {
        "saved": True,
        "project_id": project_id,
        "scene_number": scene_number,
        "path": str(target),
        "size_bytes": target.stat().st_size,
        "sha256": sha256,
        "duration_verified": False,
    }

"""Build scene-wise prompt requests for ChatGPT."""

PRODUCTION_RULES = {
    "aspect_ratio": "16:9",
    "resolution": "4K",
    "background": "Very pale or white dotted background",
    "headline": "Hindi headline in navy blue",
    "graphics": "Cyan bars, underlines and arrows",
    "illustration": "Hand-drawn technical infographic panels",
    "shading": "Light-blue shading",
    "people": "Only include people when the scene requires them; no filler characters",
    "animation_durations_seconds": [4, 6, 8],
    "animation_sequence": (
        "Begin with a blank screen. Reveal elements progressively "
        "in the order of the script, with small gaps. Do not auto-populate "
        "icons. End with a whole-page left/down scroll or clear."
    ),
    "audio": "No human voice and no background music; sound effects only.",
}


def build_prompt_package(scenes):
    if not scenes:
        raise ValueError("Prompt बनाने के लिए पहले scenes तैयार करें।")

    scene_requests = []

    for scene in scenes:
        scene_text = scene.text

        image_request = (
            "Create one detailed image-generation prompt for this exact "
            "Hindi scene. Preserve its meaning. Do not rewrite the script. "
            "Use the production style rules supplied with this request. "
            "Describe the composition, Hindi headline, infographic panels, "
            "visual elements and layout. Avoid unnecessary characters.\n\n"
            f"EXACT HINDI SCENE:\n{scene_text}"
        )

        animation_request = (
            "Create one scene-specific animation prompt for this exact "
            "Hindi scene and its image. Choose only 4, 6 or 8 seconds, "
            "using the shortest suitable duration. Start with a blank "
            "screen and reveal elements progressively in script order. "
            "Include timing, movement, transitions and sound effects. "
            "No human voice or background music.\n\n"
            f"EXACT HINDI SCENE:\n{scene_text}"
        )

        scene_requests.append({
            "scene_number": scene.number,
            "original_text": scene_text,
            "image_prompt_request": image_request,
            "animation_prompt_request": animation_request,
        })

    return {
        "version": 1,
        "scene_count": len(scene_requests),
        "production_rules": dict(PRODUCTION_RULES),
        "scenes": scene_requests,
        "status": "READY_FOR_CHATGPT",
    }


def render_chatgpt_handoff(package):
    """Render all scene requests as a copy-ready ChatGPT document."""
    import json

    if not package or not package.get("scenes"):
        raise ValueError("Export करने के लिए prompt package नहीं मिला।")

    lines = [
        "# JARVIS - ChatGPT Scene Prompt Requests",
        "",
        "Generate final image and animation prompts for each scene.",
        "Preserve the exact Hindi script. Do not rewrite it.",
        "",
        "## Production Rules",
        "",
        "```json",
        json.dumps(
            package.get("production_rules", {}),
            ensure_ascii=False,
            indent=2,
        ),
        "```",
        "",
    ]

    for scene in package["scenes"]:
        lines.extend([
            f"## Scene {scene['scene_number']}",
            "",
            "### Exact Hindi Script",
            "",
            scene["original_text"],
            "",
            "### Image Prompt Request",
            "",
            scene["image_prompt_request"],
            "",
            "### Animation Prompt Request",
            "",
            scene["animation_prompt_request"],
            "",
            "### ChatGPT Final Output",
            "",
            "IMAGE PROMPT:",
            "",
            "[Paste the final image prompt here]",
            "",
            "ANIMATION PROMPT:",
            "",
            "[Paste the final animation prompt here]",
            "",
            "---",
            "",
        ])

    return "\n".join(lines)


def save_chatgpt_handoff(package, output_path):
    from pathlib import Path

    path = Path(output_path)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(
        render_chatgpt_handoff(package),
        encoding="utf-8",
    )
    return path

"""Build and export exactly one scene request at a time for ChatGPT."""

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
            "Create exactly ONE complete image-generation prompt for ONLY "
            "the single scene below. Do not generate prompts for any other "
            "scene. Preserve the exact Hindi meaning and do not rewrite, "
            "shorten, merge or invent script content. Describe composition, "
            "view, objects, layout, lighting and necessary Hindi on-image labels. "
            "STYLE: 16:9 aspect ratio, 4K; very pale/white dotted background; "
            "navy-blue Hindi headline; cyan bars, underlines and arrows; "
            "hand-drawn technical infographic panels; light-blue shading. "
            "Include people only when genuinely required; never add filler "
            "characters or unrelated decorative icons. "
            "Return ONLY valid JSON, without markdown fences or explanation, "
            "using exactly this schema: "
            f'{{"prompts":[{{"scene_number":{scene.number},"prompt":"complete multi-sentence prompt"}}]}}. '
            "The prompts array must contain exactly one item with this scene number.\n\n"
            f"SCENE NUMBER: {scene.number}\n"
            f"EXACT ORIGINAL HINDI SCRIPT (do not alter):\n{scene_text}"
        )
        animation_request = (
            "Create exactly ONE complete animation prompt for ONLY the "
            "single scene below and its approved image. Do not include or "
            "generate any other scene. Choose only 4, 6 or 8 seconds; use "
            "the shortest suitable duration (4 simple, 6 moderate, 8 only "
            "complex). Never use 5, 7 or 9 seconds. Begin on a blank screen. "
            "Reveal elements progressively in script order with small visible "
            "gaps; no icons or objects may auto-populate. Include second-by-second "
            "reveals, movement, camera motion, transitions, and a final whole-page "
            "left/down scroll or clear. No human voice or background music; "
            "sound effects only. Return ONLY valid JSON, without markdown "
            "fences or explanation, using exactly this schema: "
            f'{{"prompts":[{{"scene_number":{scene.number},"duration_seconds":4,"prompt":"complete animation instructions"}}]}}. '
            "The array must contain exactly one item and duration_seconds must "
            "be 4, 6 or 8. IMPORTANT: the value 4 in the JSON schema is only "
            "an example placeholder, NOT a default or recommendation. Replace "
            "it with 6 for a moderately complex scene or 8 only for a complex "
            "scene; choose 4 only when the scene is simple. Always choose the "
            "shortest duration that comfortably covers all required reveals.\n\n"
            f"SCENE NUMBER: {scene.number}\n"
            f"EXACT ORIGINAL HINDI SCRIPT (do not alter):\n{scene_text}"
        )
        scene_requests.append({
            "scene_number": scene.number,
            "original_text": scene_text,
            "image_prompt_request": image_request,
            "animation_prompt_request": animation_request,
            "final_prompts_saved": False,
        })

    return {
        "version": 2,
        "scene_count": len(scene_requests),
        "production_rules": dict(PRODUCTION_RULES),
        "scenes": scene_requests,
        "status": "READY_FOR_CHATGPT",
        "next_scene_number": scene_requests[0]["scene_number"],
    }


def _select_one_scene(package, scene_number=None):
    if not package or not package.get("scenes"):
        raise ValueError("Export करने के लिए prompt package नहीं मिला।")
    scenes = package["scenes"]
    if scene_number is None:
        pending = [s for s in scenes if not s.get("final_prompts_saved", False)]
        if not pending:
            raise ValueError("सभी Scenes के final prompts पहले ही पूरे हो चुके हैं।")
        return pending[0]
    selected = next(
        (s for s in scenes if s.get("scene_number") == scene_number),
        None,
    )
    if selected is None:
        raise ValueError(f"Scene {scene_number} नहीं मिला।")
    return selected


def render_chatgpt_handoff(package, scene_number=None):
    """Render a handoff containing one scene only; batch export is rejected."""
    import json

    scene = _select_one_scene(package, scene_number)
    lines = [
        "# JARVIS - Single Scene ChatGPT Request",
        "",
        "IMPORTANT: Process ONLY the one scene shown below. Return exactly one image prompt and one animation prompt for this scene. Do not process any other scene.",
        "",
        f"## Scene {scene['scene_number']}",
        "",
        "### Exact Original Hindi Script (do not alter)",
        "",
        scene["original_text"],
        "",
        "### Production Rules",
        "",
        json.dumps(package.get("production_rules", {}), ensure_ascii=False, indent=2),
        "",
        "### Image Prompt Request",
        "",
        scene["image_prompt_request"],
        "",
        "### Animation Prompt Request",
        "",
        scene["animation_prompt_request"],
        "",
        "### Required Output",
        "",
        "Return only this scene's image prompt and animation prompt. Do not include other scene numbers.",
        "",
    ]
    return "\n".join(lines)


def save_chatgpt_handoff(package, output_path, scene_number=None):
    from pathlib import Path

    scene = _select_one_scene(package, scene_number)
    path = Path(output_path)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(
        render_chatgpt_handoff(package, scene["scene_number"]),
        encoding="utf-8",
    )
    return path

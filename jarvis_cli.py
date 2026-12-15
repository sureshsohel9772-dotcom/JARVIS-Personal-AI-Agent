"""Mobile-friendly command-line control panel for JARVIS."""

import argparse
import json
from pathlib import Path

from jarvis_core.agent import JarvisAgent
from jarvis_core.google_flow import export_google_flow_handoff, launch_google_flow


def show(data):
    print(json.dumps(data, ensure_ascii=False, indent=2, default=str))


def main():
    parser = argparse.ArgumentParser(description="JARVIS Python Control Panel")
    parser.add_argument("--data", default="data", help="JARVIS data directory")
    sub = parser.add_subparsers(dest="command")

    create = sub.add_parser("create", help="Create a YouTube project")
    create.add_argument("project_id")
    create.add_argument("script_file")
    create.add_argument("voiceover_file")

    for name in ("analyze", "prompts", "export", "start", "run", "flow"):
        item = sub.add_parser(name)
        item.add_argument("project_id")

    imp = sub.add_parser("import")
    imp.add_argument("project_id")
    imp.add_argument("json_file")

    clip = sub.add_parser("import-clip", help="Import a downloaded Google Flow scene clip")
    clip.add_argument("project_id")
    clip.add_argument("scene_number", type=int)
    clip.add_argument("video_file")

    image = sub.add_parser("import-image", help="Import a Meta AI scene image")
    image.add_argument("project_id")
    image.add_argument("scene_number", type=int)
    image.add_argument("image_file")

    sub.add_parser("status")
    sub.add_parser("pause")
    sub.add_parser("resume")

    complete = sub.add_parser("complete", help="Complete a user-gated workflow step")
    complete.add_argument("task_id")
    complete.add_argument("artifact_json", help="JSON file containing the verified step result")

    cancel = sub.add_parser("cancel")
    cancel.add_argument("task_id")

    args = parser.parse_args()
    agent = JarvisAgent(args.data)

    try:
        if args.command == "create":
            script_path = Path(args.script_file)
            voice_path = Path(args.voiceover_file)

            if not script_path.is_file():
                raise FileNotFoundError(f"Script file नहीं मिली: {script_path}")
            if not voice_path.is_file():
                raise FileNotFoundError(f"Voiceover file नहीं मिली: {voice_path}")

            script = script_path.read_text(encoding="utf-8")
            project = agent.create_project(
                args.project_id, script, str(voice_path.resolve())
            )
            show({
                "ok": True,
                "project_id": project.project_id,
                "scene_count": len(project.scenes),
            })

        elif args.command == "analyze":
            scenes = agent.analyze_project_script(args.project_id)
            show({
                "project_id": args.project_id,
                "scene_count": len(scenes),
                "scenes": [
                    {"number": scene.number, "text": scene.text}
                    for scene in scenes
                ],
            })

        elif args.command == "prompts":
            show(agent.create_prompt_package(args.project_id))

        elif args.command == "flow":
            project = agent.projects.load(args.project_id)
            if project is None:
                raise ValueError("Project नहीं मिला।")
            path = export_google_flow_handoff(project)
            launch = launch_google_flow()
            show({
                "ok": True,
                "handoff_file": str(path),
                "google_flow_url": "https://labs.google/fx/tools/flow",
                "launched": launch["launched"],
                "launch_detail": launch["detail"],
                "next_step": "Google Flow में scene images और animation prompts इस्तेमाल करें।",
            })

        elif args.command == "export":
            path = agent.export_chatgpt_requests(args.project_id)
            show({"ok": True, "export_path": str(path)})

        elif args.command == "import":
            show(agent.import_final_prompts(args.project_id, args.json_file))

        elif args.command == "import-clip":
            result = agent.import_google_flow_clip(
                args.project_id, args.scene_number, args.video_file
            )
            show(result)

        elif args.command == "import-image":
            result = agent.import_meta_ai_image(
                args.project_id, args.scene_number, args.image_file
            )
            show(result)

        elif args.command == "start":
            task = agent.start_youtube_workflow(args.project_id)
            show({"ok": True, "task_id": task.task_id, "status": task.status.value})

        elif args.command == "run":
            task = agent.run_next_step(args.project_id)
            if task is None:
                show({"ok": False, "message": "इस Project के लिए कोई queued task नहीं मिला।"})
            else:
                show({
                    "task_id": task.task_id,
                    "project_id": task.project_id,
                    "status": task.status.value,
                    "current_step": task.current_step,
                    "artifacts": task.artifacts,
                })

        elif args.command == "status":
            show([
                {
                    "task_id": task.task_id,
                    "project_id": task.project_id,
                    "status": task.status.value,
                    "current_step": task.current_step,
                }
                for task in agent.tasks.tasks
            ])

        elif args.command == "pause":
            agent.pause()
            show({"ok": True, "message": "Pause request भेज दी गई।"})

        elif args.command == "resume":
            agent.resume()
            show({"ok": True, "message": "Resume request भेज दी गई।"})

        elif args.command == "complete":
            artifact_path = Path(args.artifact_json)
            if not artifact_path.is_file():
                raise FileNotFoundError(f"Verification JSON file नहीं मिली: {artifact_path}")
            artifact = json.loads(artifact_path.read_text(encoding="utf-8"))
            if not isinstance(artifact, dict) or not artifact:
                raise ValueError("Verified artifact JSON एक non-empty object होना चाहिए।")
            completed = agent.complete_user_step(args.task_id, artifact)
            show({
                "ok": completed,
                "message": (
                    "Step complete; next workflow step queued."
                    if completed else
                    "Step complete नहीं हुआ: task WAITING_USER में नहीं है या artifact invalid है।"
                ),
            })

        elif args.command == "cancel":
            show({"ok": agent.cancel(args.task_id)})

        else:
            parser.print_help()

    except (ValueError, OSError, json.JSONDecodeError) as exc:
        print(f"JARVIS ERROR: {exc}")
        raise SystemExit(1)


if __name__ == "__main__":
    main()

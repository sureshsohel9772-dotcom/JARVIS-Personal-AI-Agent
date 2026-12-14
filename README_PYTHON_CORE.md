# JARVIS Python Agent Core

This is an additive, platform-independent Python orchestration core. It keeps the
user's original Hindi script and voice-over unchanged and manages the YouTube
production workflow without pretending that external apps were controlled.

## Included

- Stores the exact user-provided Hindi script and ordered scenes.
- Stores the user's original voice-over path and verifies its SHA-256 hash.
- Creates the nine-stage YouTube production workflow.
- Persists FIFO tasks, step status, pause/resume/cancel state and restart recovery.
- Exports ChatGPT requests one scene at a time, in strict scene order.
- Prefers the installed Google Flow Android app and falls back to the official Flow web app in Chrome when the native app is unavailable.
- Advances to the next scene only after the current scene's image and animation
  prompts have been saved.
- Imports one scene's final prompts per JSON file.
- Does not mark external ChatGPT, Meta AI, Google Flow or VN Editor work complete
  until a verified result is supplied.

## Requirements

Python 3.10+; standard library only.

## Quick start

```python
from jarvis_core.agent import JarvisAgent

agent = JarvisAgent("./jarvis_data")
project = agent.create_project(
    project_id="my-youtube-project",
    script="यहाँ आपकी अपनी पूरी हिंदी स्क्रिप्ट",
    voiceover_path="/path/to/your_voiceover.wav",
)

task = agent.start_youtube_workflow(project.project_id)
print(task.task_id)

# Runs the automatic validation and script-analysis steps.
# It pauses at the first step that requires an external app/user action.
print(agent.run_next_step(project.project_id))

# Export exactly one pending scene to a separate Markdown file.
scene_file = agent.export_chatgpt_requests(project.project_id)
print(scene_file)
```

After ChatGPT has returned the prompts for that scene, save them before
exporting the next scene:

```python
agent.save_final_prompts(
    project_id="my-youtube-project",
    scene_number=1,
    image_prompt="Final image prompt for Scene 1",
    animation_prompt="Final animation prompt for Scene 1",
)
```

## Run tests

```bash
python -m unittest discover -s tests -v
```

## Important platform boundary

This core is Python-only. A regular Android app cannot use Python alone to
provide all Android Accessibility Service / OS-level UI automation. Those
capabilities need a separately approved platform bridge. This core intentionally
keeps workflow state independent and does not pretend third-party apps were
controlled.

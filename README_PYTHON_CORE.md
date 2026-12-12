# JARVIS Python Agent Core (Phase 1)

This is an additive, platform-independent Python orchestration core. It does not replace
or edit the existing Android project.

## Included
- Stores the exact user-provided Hindi script (never generates or rewrites it).
- Copies the user's original voiceover and verifies its SHA-256 hash.
- Creates the nine-stage YouTube production workflow.
- Persists FIFO tasks and step status.
- Supports pause, resume, cancel, user-waiting and restart recovery.
- Does not report ChatGPT, Meta AI, Google Flow or VN Editor actions as complete
  until an adapter returns a verified `completed` result.

## Requirements
Python 3.10+; standard library only.

## Quick start
```python
from jarvis_core.agent import JarvisAgent

agent = JarvisAgent("./jarvis_data")
created = agent.create_youtube_project(
    title="My YouTube Project",
    exact_script="यहाँ आपकी अपनी पूरी हिंदी स्क्रिप्ट",
    original_voiceover_file="/path/to/your_voiceover.wav",
)
print(created["task"]["task_id"])
print(agent.tasks.run_next())  # WAITING_USER until the first real adapter is connected
```

## Run tests
```bash
python -m unittest discover -s tests -v
```

## Important platform boundary
This core is Python-only. A regular Android app cannot use Python alone to provide
all Android Accessibility Service / OS-level UI automation. Those capabilities need
a separately approved bridge or a platform component. This phase intentionally keeps
the workflow engine independent and does not pretend third-party apps were controlled.

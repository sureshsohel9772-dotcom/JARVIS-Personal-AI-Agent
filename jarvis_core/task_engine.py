import json
import threading
import time
import uuid
from pathlib import Path

from .models import TaskStatus, WorkflowTask
from .workflow import get_workflow


class TaskEngine:
    def __init__(self, state_file="data/task_state.json"):
        self.state_file = Path(state_file)
        self.state_file.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self.tasks = []
        self._paused = False
        self._cancelled = False
        self._load()

    def _save(self):
        data = [
            {
                "task_id": t.task_id,
                "project_id": t.project_id,
                "status": t.status.value,
                "current_step": t.current_step,
                "artifacts": t.artifacts,
            }
            for t in self.tasks
        ]
        self.state_file.write_text(
            json.dumps(data, ensure_ascii=False, indent=2),
            encoding="utf-8",
        )

    def _load(self):
        if not self.state_file.exists():
            return
        try:
            data = json.loads(self.state_file.read_text(encoding="utf-8"))
            for item in data:
                status = TaskStatus(item["status"])
                if status == TaskStatus.RUNNING:
                    status = TaskStatus.QUEUED
                self.tasks.append(
                    WorkflowTask(
                        task_id=item["task_id"],
                        project_id=item["project_id"],
                        status=status,
                        current_step=item["current_step"],
                        artifacts=item.get("artifacts", []),
                    )
                )
        except (ValueError, KeyError, TypeError, json.JSONDecodeError):
            self.tasks = []

    def enqueue(self, project_id):
        with self._lock:
            task = WorkflowTask(
                task_id=str(uuid.uuid4()),
                project_id=project_id,
            )
            self.tasks.append(task)
            self._save()
            return task

    def next_task(self):
        with self._lock:
            return next(
                (t for t in self.tasks if t.status == TaskStatus.QUEUED),
                None,
            )

    def pause(self):
        self._paused = True

    def resume(self):
        self._paused = False

    def cancel(self, task_id):
        with self._lock:
            task = next((t for t in self.tasks if t.task_id == task_id), None)
            if task is None:
                return False
            task.status = TaskStatus.CANCELLED
            self._cancelled = True
            self._save()
            return True

    def run_next(self, project_id):
        with self._lock:
            task = self.next_task()
            if task is None or task.project_id != project_id:
                return None
            self._cancelled = False
            task.status = TaskStatus.RUNNING
            self._save()

        steps = get_workflow()
        while task.current_step < len(steps):
            if self._cancelled:
                return task

            while self._paused and not self._cancelled:
                task.status = TaskStatus.PAUSED
                self._save()
                time.sleep(0.2)

            if self._cancelled:
                return task

            step = steps[task.current_step]
            if step.requires_user:
                task.status = TaskStatus.WAITING_USER
                self._save()
                return task

            task.current_step += 1
            self._save()

        task.status = TaskStatus.COMPLETED
        self._save()
        return task

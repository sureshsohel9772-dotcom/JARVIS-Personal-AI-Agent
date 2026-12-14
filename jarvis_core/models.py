from dataclasses import dataclass, field
from enum import Enum
from typing import Optional


class TaskStatus(str, Enum):
    QUEUED = "QUEUED"
    RUNNING = "RUNNING"
    PAUSED = "PAUSED"
    WAITING_USER = "WAITING_USER"
    COMPLETED = "COMPLETED"
    FAILED = "FAILED"
    CANCELLED = "CANCELLED"


@dataclass
class Project:
    project_id: str
    script: str
    voiceover_path: Optional[str] = None
    voiceover_sha256: Optional[str] = None
    scenes: list = field(default_factory=list)
    prompt_package: Optional[dict] = None


@dataclass
class WorkflowTask:
    task_id: str
    project_id: str
    status: TaskStatus = TaskStatus.QUEUED
    current_step: int = 0
    artifacts: list = field(default_factory=list)
    cancel_requested: bool = False

import hashlib
from pathlib import Path


def calculate_sha256(file_path):
    path = Path(file_path)

    if not path.is_file():
        raise FileNotFoundError(f"Voiceover file नहीं मिली: {path}")

    digest = hashlib.sha256()

    with path.open("rb") as audio:
        for chunk in iter(lambda: audio.read(1024 * 1024), b""):
            digest.update(chunk)

    return digest.hexdigest()


def verify_voiceover(file_path, expected_sha256):
    if not expected_sha256:
        raise ValueError("Expected SHA-256 hash जरूरी है।")

    actual = calculate_sha256(file_path)
    return actual.lower() == expected_sha256.lower()

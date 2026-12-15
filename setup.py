"""Download and verify the face models used by the Android build."""
import hashlib
from pathlib import Path
import shutil
import tempfile
import urllib.request

ROOT = Path(__file__).resolve().parent
MODELS = {
    "face_detection_yunet_2023mar": "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4",
    "face_recognition_sface_2021dec": "0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79",
}
def fetch(url, dest, digest=None):
    dest.parent.mkdir(parents=True, exist_ok=True)
    if digest and dest.exists() and hashlib.sha256(dest.read_bytes()).hexdigest() == digest:
        return
    with tempfile.NamedTemporaryFile(dir=dest.parent, delete=False) as tmp:
        path = Path(tmp.name)
    try:
        with urllib.request.urlopen(url, timeout=90) as src, path.open("wb") as out:
            shutil.copyfileobj(src, out)
        if digest and hashlib.sha256(path.read_bytes()).hexdigest() != digest:
            raise ValueError(f"Digest mismatch: {dest.name}")
        path.replace(dest)
    finally:
        path.unlink(missing_ok=True)

if __name__ == "__main__":
    for stem, digest in MODELS.items():
        repo = stem.rsplit("_", 1)[0]
        url = f"https://huggingface.co/opencv/{repo}/resolve/main/{stem}.onnx"
        fetch(url, ROOT / "app/src/main/assets" / (stem + ".onnx"), digest)
    print("Face models are ready.")

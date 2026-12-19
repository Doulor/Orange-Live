"""Prepare the reproducible, offline Android ASR payload. Python 3.10+; no pip required."""
from pathlib import Path
from hashlib import sha256
import tarfile
from urllib.request import urlopen
import shutil

ROOT = Path(__file__).resolve().parents[1] / '.reference' / 'asr04'
MODEL = 'sherpa-onnx-x-asr-160ms-streaming-zipformer-transducer-zh-en-punct-int8-2026-06-05'
RELEASE = 'https://github.com/k2-fsa/sherpa-onnx/releases/download/'
FILES = {
    'sherpa.aar': ('v2.0.4/sherpa-onnx-static-link-onnxruntime-2.0.4.aar', '0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087'),
    'model.tar.bz2': ('asr-models/' + MODEL + '.tar.bz2', '8a6fca056e1a342546edd78be4d50274e2c01898e7b8ae8fc336f6410319c399'),
}


def digest(path):
    h = sha256()
    with path.open('rb') as f:
        for block in iter(lambda: f.read(1024 * 1024), b''):
            h.update(block)
    return h.hexdigest()


def prepare():
    dest = ROOT / 'assets' / 'speech'
    dest.mkdir(parents=True, exist_ok=True)
    for name, (url, expected) in FILES.items():
        target = ROOT / name
        if not target.is_file() or digest(target) != expected:
            with urlopen(RELEASE + url, timeout=240) as response, target.open('wb') as out:
                shutil.copyfileobj(response, out)
        if digest(target) != expected:
            raise ValueError('Release checksum mismatch: ' + name)
        print('Verified', name)
    required = {'encoder.int8.onnx', 'decoder.onnx', 'joiner.int8.onnx', 'tokens.txt'}
    with tarfile.open(ROOT / 'model.tar.bz2', 'r|bz2') as archive:
        for item in archive:
            name = Path(item.name).name
            if name not in required or item.name != MODEL + '/' + name or not item.isfile():
                continue
            with archive.extractfile(item) as payload, (dest / name).open('wb') as output:
                shutil.copyfileobj(payload, output)
            required.remove(name)
            print(name, digest(dest / name))
    if required:
        raise ValueError('Missing speech assets: ' + ', '.join(required))


if __name__ == '__main__':
    prepare()

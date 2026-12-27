"""스크립트를 불러오기만 해서는 외부 명령 실행이나 파일 변경이 없어야 한다.

수정 전 startup.py는 불러오면 바로 docker를 실행하고 결과 파일을 덮어썼다. 별도 프로세스에서 Python 감사 이벤트로 막고 확인한다.
"""
import subprocess
import sys
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parents[1]
PROBE = """
import importlib, os, sys
sys.dont_write_bytecode = True
sys.path.insert(0, sys.argv[1])
import boto3, numpy, psutil, uuid, platform  # 라이브러리 자체의 동작은 보지 않는다
WRITE = os.O_WRONLY | os.O_RDWR | os.O_CREAT | os.O_TRUNC | os.O_APPEND
def hook(event, args):
    if event in ("subprocess.Popen", "os.system", "os.remove", "os.rename", "os.mkdir", "os.rmdir", "shutil.rmtree", "socket.connect"):
        raise RuntimeError(f"불러올 때 실행됨: {event} {args[:2]}")
    if event == "open" and isinstance(args[2], int) and args[2] & WRITE:
        raise RuntimeError(f"불러올 때 파일을 씀: {args[0]}")
sys.addaudithook(hook)
importlib.import_module(sys.argv[2])
"""


class ImportHasNoSideEffect(unittest.TestCase):
    def test_every_script(self):
        names = sorted(p.stem for p in SCRIPTS.glob("*.py"))
        self.assertIn("startup", names)
        for name in names:
            with self.subTest(name):
                done = subprocess.run([sys.executable, "-c", PROBE, str(SCRIPTS), name], capture_output=True, text=True, encoding="utf-8", env=None, timeout=60)
                self.assertEqual(0, done.returncode, done.stderr[-400:])


if __name__ == "__main__":
    unittest.main()

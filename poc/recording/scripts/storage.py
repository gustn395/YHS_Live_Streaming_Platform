"""Storage 비교(SeaweedFS·R2). 같은 파일로 같은 항목을 확인한다. guard.py를 거쳐 실행한다.

  data/venv/Scripts/python scripts/storage.py seaweedfs|r2 <MP4> [--leak-check]
  data/venv/Scripts/python scripts/storage.py cleanup data/pending/<기록>.json

- 접속 정보는 .env에서만 읽는다. 출력·결과 파일·예외·SDK 디버그 로그 모두 쿼리 문자열과 서명 값을 지운 뒤 내보낸다.
- 끝날 때 이 실행이 만든 객체와 미완료 업로드를 지우고 남은 것이 없는지 확인한다. 다른 객체는 건드리지 않는다.
- 만들기 전에 실행 기록(버킷·접두사)을 data/pending/에 남기고, 정리를 확인한 뒤 지운다. 강제 종료돼 정리하지 못했으면
  기록이 남으므로, 그 실행이 끝난 것을 확인하고 cleanup으로 정리한다.
- 분할 업로드의 상세 장애 복구는 RC-BE-05 범위다. 여기서는 미완료 업로드의 조회와 취소만 본다.
"""
import argparse
import hashlib
import io
import json
import logging
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid
from pathlib import Path

import boto3
from boto3.exceptions import Boto3Error
from boto3.s3.transfer import TransferConfig
from botocore.config import Config
from botocore.exceptions import BotoCoreError, ClientError

from poclib import RedactingFormatter, redact

ROOT = Path(__file__).resolve().parents[1]
PENDING = ROOT / "data/pending"
results = {}


def env():
    return dict(line.split("=", 1) for line in (ROOT / ".env").read_text(encoding="utf-8").splitlines() if "=" in line and not line.startswith("#"))


def page_origin(config):
    return f"https://{config['POC_LAN_IP']}:{config['POC_HTTPS_PORT']}"


def record(name, value):
    results[name] = value
    print(redact(f"{name}: {json.dumps(value, ensure_ascii=False)}"), flush=True)


def http(url, method="GET", headers=None):
    """(상태, 고른 응답 헤더, 본문 앞부분). 실패한 응답도 예외로 올리지 않는다(예외에 URL이 들어가지 않게)."""
    request = urllib.request.Request(url, method=method, headers=headers or {})
    try:
        response = urllib.request.urlopen(request, timeout=30)
    except urllib.error.HTTPError as e:
        response = e
    with response:
        body = response.read(2_000_000)
        keep = ("Content-Range", "Content-Length", "Accept-Ranges", "Content-Type", "Access-Control-Allow-Origin", "Access-Control-Expose-Headers", "ETag")
        return response.status, {k: response.headers[k] for k in keep if response.headers[k]}, body


def error_code(body):
    found = re.search(rb"<Code>(\w+)</Code>", body)
    return found.group(1).decode() if found else None


def endpoint_for(target, config):
    return "http://127.0.0.1:8343" if target == "seaweedfs" else config["R2_ENDPOINT"]


def client(target, config):
    names, region = (("POC_S3_ACCESS_KEY", "POC_S3_SECRET_KEY"), "us-east-1") if target == "seaweedfs" else (("R2_ACCESS_KEY", "R2_SECRET_KEY"), "auto")
    key, secret = (config[name] for name in names)
    return boto3.client("s3", endpoint_url=endpoint_for(target, config), aws_access_key_id=key, aws_secret_access_key=secret, region_name=region,
                        config=Config(signature_version="s3v4", s3={"addressing_style": "path"}, retries={"max_attempts": 2}))


def attempt(call):
    try:
        call()
        return "ok"
    except ClientError as e:
        return f"{e.response['ResponseMetadata']['HTTPStatusCode']} {e.response['Error']['Code']}"


def fingerprint(endpoint):
    return hashlib.sha256(endpoint.encode()).hexdigest()


def save_record(target, bucket, prefix, endpoint, folder=PENDING):
    """정리에 필요한 값만 남긴다. 키·서명 URL은 넣지 않고, 접속 주소는 같은 곳인지 비교할 해시만 넣는다."""
    folder.mkdir(parents=True, exist_ok=True)
    path = folder / f"{target}-{prefix.strip('/').rsplit('/', 1)[-1]}.json"
    path.write_text(json.dumps({"target": target, "bucket": bucket, "prefix": prefix, "endpoint_sha256": fingerprint(endpoint)}), encoding="utf-8")
    return path


def clean_run(s3, target, bucket, prefix, path):
    """이 실행의 데이터만 지우고, 남은 것이 없음을 확인했을 때만 기록을 지운다. 확인하면 True."""
    try:
        clean = cleanup(s3, bucket, prefix) == [0, 0]
        if target == "seaweedfs":
            outcome = attempt(lambda: s3.delete_bucket(Bucket=bucket))
            record("bucket_removed", outcome)
            clean = clean and outcome == "ok"
    except ClientError as e:
        # 실행마다 새로 만드는 SeaweedFS 버킷이 없으면 만들기 전에 끝난 것이다. R2는 버킷이 있어야 하므로 실패다.
        clean = target == "seaweedfs" and e.response["Error"]["Code"] == "NoSuchBucket"
        record("cleanup_error", e.response["Error"]["Code"])
    if clean:
        path.unlink()
    else:
        print(f"정리를 확인하지 못했다. 기록을 남긴다: {path.name}", file=sys.stderr)
    return clean


def recover(path, connect=client):
    config = env()  # 한 번만 읽는다. 확인한 접속 주소와 실제로 정리하는 곳이 달라지지 않는다.
    run = json.loads(path.read_text(encoding="utf-8"))
    if fingerprint(endpoint_for(run["target"], config)) != run["endpoint_sha256"]:
        print("기록을 남긴 Storage와 지금 .env의 접속 주소가 다르다. 정리하지 않는다.", file=sys.stderr)
        return 1
    return 0 if clean_run(connect(run["target"], config), run["target"], run["bucket"], run["prefix"], path) else 1


def deletion_check(sign, fetch, delete):
    """검사 직전에 발급한 URL로 접근되는 것을 확인하고 지운 뒤, 같은 URL의 응답이 만료가 아니라 객체 없음인지 본다."""
    url = sign()
    before = fetch(url)[0]
    delete()
    status, _, answer = fetch(url)
    code = error_code(answer)
    return {"before": before, "after": status, "code": code, "verified": before == 206 and (status, code) == (404, "NoSuchKey")}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("target", choices=["seaweedfs", "r2", "cleanup"])
    parser.add_argument("file", type=Path, help="MP4. cleanup이면 data/pending의 실행 기록")
    parser.add_argument("--leak-check", action="store_true")
    args = parser.parse_args()
    if args.target == "cleanup":
        return recover(args.file)
    return measure(args.target, args.file, args.leak_check)


def measure(target, file, only_leak_check=False, connect=client):
    # 읽을 수 없는 파일이면 버킷을 만들기 전에 끝난다.
    size, digest = file.stat().st_size, hashlib.sha256(file.read_bytes()).hexdigest()
    config = env()  # 한 번만 읽는다. 접속한 곳과 실행 기록이 달라지지 않는다.
    s3, origin = connect(target, config), page_origin(config)
    # SeaweedFS는 매번 새 버킷을 쓴다. 앞 실행의 CORS 설정이 남으면 cors_before가 기본값이 아니다.
    bucket = f"recording-poc-{uuid.uuid4().hex[:8]}" if target == "seaweedfs" else config["R2_BUCKET"]
    prefix = f"rc-be-01/{uuid.uuid4().hex}/"
    key = prefix + "final.mp4"
    sign = lambda k, seconds: s3.generate_presigned_url("get_object", Params={"Bucket": bucket, "Key": k}, ExpiresIn=seconds)
    if only_leak_check:
        return leak_check(s3, bucket, key, sign, origin)
    clean = False
    path = save_record(target, bucket, prefix, endpoint_for(target, config))
    try:
        if target == "seaweedfs":
            s3.create_bucket(Bucket=bucket)
        started = time.perf_counter()
        s3.upload_file(str(file), bucket, key, ExtraArgs={"ContentType": "video/mp4", "Metadata": {"sha256": digest}},
                       Config=TransferConfig(multipart_threshold=8 * 2**20, multipart_chunksize=8 * 2**20, max_concurrency=4))
        record("upload_multipart", {"mb": round(size / 1e6, 1), "sec": round(time.perf_counter() - started, 2)})
        head = s3.head_object(Bucket=bucket, Key=key)
        record("head_object", {"size_match": head["ContentLength"] == size, "type": head["ContentType"], "metadata_match": head["Metadata"].get("sha256") == digest, "etag": head["ETag"]})
        body = s3.get_object(Bucket=bucket, Key=key)["Body"]
        got = hashlib.sha256()
        for chunk in body.iter_chunks(1 << 20):
            got.update(chunk)
        record("download_sha256_match", got.hexdigest() == digest)
        small = file.read_bytes()[:1_000_000]
        s3.put_object(Bucket=bucket, Key=prefix + "single.bin", Body=small)
        record("single_put_etag_is_md5", s3.head_object(Bucket=bucket, Key=prefix + "single.bin")["ETag"].strip('"') == hashlib.md5(small).hexdigest())

        # 묶음마다 새로 발급한다. 앞 검사가 오래 걸려도 만료 때문에 결과가 바뀌지 않는다.
        good = sign(key, 120)
        plain = good.split("?")[0]
        status, _, answer = http(plain)
        record("anonymous_get", [status, error_code(answer)])
        status, _, answer = http(plain[: -len(key)] + "?list-type=2")
        record("anonymous_list", [status, error_code(answer)])
        status, _, answer = http(re.sub(r"(X-Amz-Signature=)..", r"\g<1>00", good))
        record("tampered_signature", [status, error_code(answer)])
        status, _, answer = http(good.replace("final.mp4", "single.bin"))
        record("signature_for_other_key", [status, error_code(answer)])
        record("presigned_get_with_head_method", http(good, "HEAD")[0])

        good = sign(key, 120)
        for name, value in {"first": "bytes=0-99", "middle": f"bytes={size // 2}-{size // 2 + 99}", "suffix": "bytes=-100", "open_end": f"bytes={size - 50}-", "beyond_end": f"bytes={size}-"}.items():
            status, headers, answer = http(good, headers={"Range": value})
            expected = {"first": slice(0, 100), "middle": slice(size // 2, size // 2 + 100), "suffix": slice(size - 100, size), "open_end": slice(size - 50, size)}.get(name)
            same = answer == file.read_bytes()[expected] if expected else None
            record(f"range_{name}", [status, headers.get("Content-Range"), same])

        good = sign(key, 120)
        record("cors_before", http(good, headers={"Range": "bytes=0-9", "Origin": origin})[1].get("Access-Control-Allow-Origin"))
        rule = {"AllowedOrigins": [origin], "AllowedMethods": ["GET", "HEAD"], "AllowedHeaders": ["range"], "ExposeHeaders": ["Content-Range", "Content-Length", "ETag"], "MaxAgeSeconds": 60}
        record("put_bucket_cors", attempt(lambda: s3.put_bucket_cors(Bucket=bucket, CORSConfiguration={"CORSRules": [rule]})))
        for _ in range(15):  # 설정이 퍼질 시간을 준다
            if http(good, headers={"Range": "bytes=0-9", "Origin": origin})[1].get("Access-Control-Allow-Origin"):
                break
            time.sleep(2)
        good = sign(key, 120)
        record("cors_allowed_origin", http(good, headers={"Range": "bytes=0-9", "Origin": origin})[1])
        record("cors_other_origin", http(good, headers={"Range": "bytes=0-9", "Origin": "https://other.example"})[1].get("Access-Control-Allow-Origin"))
        status, headers, _ = http(good, "OPTIONS", {"Origin": origin, "Access-Control-Request-Method": "GET", "Access-Control-Request-Headers": "range"})
        record("cors_preflight", [status, headers.get("Access-Control-Allow-Origin")])

        short = sign(key, 5)
        before = http(short, headers={"Range": "bytes=0-9"})[0]
        time.sleep(8)
        status, _, answer = http(short, headers={"Range": "bytes=0-9"})
        record("expired_url", {"before": before, "after": status, "code": error_code(answer), "reissued": http(sign(key, 60), headers={"Range": "bytes=0-9"})[0]})
        browser_check(key, sign, origin)

        upload = s3.create_multipart_upload(Bucket=bucket, Key=prefix + "partial.mp4")
        s3.upload_part(Bucket=bucket, Key=prefix + "partial.mp4", UploadId=upload["UploadId"], PartNumber=1, Body=file.read_bytes()[: 5 * 2**20])
        mine = lambda: len(s3.list_multipart_uploads(Bucket=bucket, Prefix=prefix).get("Uploads", []))
        hidden = "Contents" not in s3.list_objects_v2(Bucket=bucket, Prefix=prefix + "partial")
        found = mine()
        s3.abort_multipart_upload(Bucket=bucket, Key=prefix + "partial.mp4", UploadId=upload["UploadId"])
        record("incomplete_upload", {"hidden_from_object_list": hidden, "listed": found, "after_abort": mine()})

        record("deleted_object_with_valid_url", deletion_check(sign=lambda: sign(key, 120), fetch=lambda url: http(url, headers={"Range": "bytes=0-9"}),
                                                                delete=lambda: s3.delete_object(Bucket=bucket, Key=key)))
        record("delete_again", attempt(lambda: s3.delete_object(Bucket=bucket, Key=key)))
    finally:
        try:
            clean = clean_run(s3, target, bucket, prefix, path)
        finally:
            out = ROOT / "data/results" / f"storage-{target}.json"
            out.write_text(redact(json.dumps(results, ensure_ascii=False, indent=1)), encoding="utf-8")
    return 0 if clean and results["deleted_object_with_valid_url"]["verified"] else 1


def browser_check(key, sign, origin):
    """URL은 명령 인자가 아니라 표준 입력으로 넘긴다(프로세스 목록에 남지 않게)."""
    job = json.dumps({"origin": origin, "short": sign(key, 12), "long": sign(key, 300)})
    done = subprocess.run(["node", str(ROOT / "scripts/play-url.mjs")], input=job, capture_output=True, text=True, encoding="utf-8", timeout=180)
    if done.returncode:
        raise RuntimeError(redact(f"브라우저 확인 실패: {done.stdout} {done.stderr}"))
    record("browser", json.loads(done.stdout))


def cleanup(s3, bucket, prefix):
    for upload in s3.list_multipart_uploads(Bucket=bucket, Prefix=prefix).get("Uploads", []):
        s3.abort_multipart_upload(Bucket=bucket, Key=upload["Key"], UploadId=upload["UploadId"])
    for item in s3.list_objects_v2(Bucket=bucket, Prefix=prefix).get("Contents", []):
        s3.delete_object(Bucket=bucket, Key=item["Key"])
    left = [s3.list_objects_v2(Bucket=bucket, Prefix=prefix).get("KeyCount", 0), len(s3.list_multipart_uploads(Bucket=bucket, Prefix=prefix).get("Uploads", []))]
    record("cleanup_left_objects_uploads", left)
    return left


def leak_problems(stdout, returncode, found, other):
    """유출 점검이 통과하지 못한 이유. 브라우저가 의도한 서명 URL에서 실패했다는 표시가 없으면 점검하지 못한 것이다."""
    try:
        probe = json.loads(stdout.strip().splitlines()[-1])
    except (ValueError, IndexError):
        probe = {}
    problems = []
    if returncode == 0 or probe.get("leakProbe") != "navigation_failed" or not probe.get("urlInError"):
        problems.append("브라우저가 의도한 URL에서 실패하지 않아 점검하지 못했다")
    if found or other:
        problems.append("서명이나 키가 남았다")
    return problems


def leak_check(s3, bucket, key, sign, origin):
    """SDK 디버그 로그, 예외 Traceback, 브라우저 자동화 실패를 일부러 만들고 서명 값이 남는지 본다."""
    stream = io.StringIO()
    handler = logging.StreamHandler(stream)
    handler.setFormatter(RedactingFormatter("%(name)s %(message)s"))
    root = logging.getLogger()
    root.addHandler(handler)
    root.setLevel(logging.DEBUG)
    url = sign(key, 30)
    attempt(lambda: s3.head_object(Bucket=bucket, Key=key))
    try:
        raise RuntimeError(url)
    except RuntimeError:
        logging.exception("재생 실패 %s", url)
    try:
        broken = boto3.client("s3", endpoint_url="http://127.0.0.1:9", aws_access_key_id="x", aws_secret_access_key="y", region_name="auto", config=Config(retries={"max_attempts": 1}))
        broken.head_object(Bucket=bucket, Key=key)
    except BotoCoreError:
        logging.exception("연결 실패")
    done = subprocess.run(["node", str(ROOT / "scripts/play-url.mjs")], input=json.dumps({"origin": origin, "short": url, "long": url, "fail": True}),
                          capture_output=True, text=True, encoding="utf-8", timeout=120)
    text = stream.getvalue() + done.stdout + done.stderr
    signature = re.search(r"X-Amz-Signature=(\w+)", url).group(1)
    secrets = {"signature": signature, "signature_param": "X-Amz-Signature=", "access_key": s3._request_signer._credentials.access_key, "secret_key": s3._request_signer._credentials.secret_key}
    found = [name for name, value in secrets.items() if value in text]
    other = len(re.findall(r"Signature=[0-9a-f]{16}", text))
    root.removeHandler(handler)
    print(json.dumps({"log_chars": len(text), "debug_lines": text.count("\n"), "problems": leak_problems(done.stdout, done.returncode, found, other), "browser_error": redact(done.stderr.strip())[:300], "leaked": found, "raw_signatures": other}, ensure_ascii=False))
    return 1 if leak_problems(done.stdout, done.returncode, found, other) else 0


def cli(command=main):
    """예외도 서명 값을 지운 뒤 내보낸다."""
    try:
        return command()
    except (ClientError, BotoCoreError, Boto3Error, RuntimeError, OSError) as e:
        print(redact(f"실패: {type(e).__name__}: {e}"), file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(cli())

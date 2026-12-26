"""Storage 비교(SeaweedFS·R2). 같은 파일로 같은 항목을 확인한다. guard.py를 거쳐 실행한다.

  data/venv/Scripts/python scripts/storage.py seaweedfs|r2 <MP4> [--leak-check]

- 접속 정보는 .env에서만 읽는다. 출력·결과 파일·예외·SDK 디버그 로그 모두 쿼리 문자열과 서명 값을 지운 뒤 내보낸다.
- 끝날 때 이 실행이 만든 객체와 미완료 업로드를 지우고 남은 것이 없는지 확인한다. 다른 객체는 건드리지 않는다.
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
from boto3.s3.transfer import TransferConfig
from botocore.config import Config
from botocore.exceptions import BotoCoreError, ClientError

from poclib import RedactingFormatter, redact

ROOT = Path(__file__).resolve().parents[1]
ENV = dict(line.split("=", 1) for line in (ROOT / ".env").read_text(encoding="utf-8").splitlines() if "=" in line and not line.startswith("#"))
ORIGIN = f"https://{ENV['POC_LAN_IP']}:{ENV['POC_HTTPS_PORT']}"
results = {}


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


def client(target):
    if target == "seaweedfs":
        endpoint, key, secret, region = "http://127.0.0.1:8343", ENV["POC_S3_ACCESS_KEY"], ENV["POC_S3_SECRET_KEY"], "us-east-1"
    else:
        endpoint, key, secret, region = ENV["R2_ENDPOINT"], ENV["R2_ACCESS_KEY"], ENV["R2_SECRET_KEY"], "auto"
    return boto3.client("s3", endpoint_url=endpoint, aws_access_key_id=key, aws_secret_access_key=secret, region_name=region,
                        config=Config(signature_version="s3v4", s3={"addressing_style": "path"}, retries={"max_attempts": 2}))


def attempt(call):
    try:
        call()
        return "ok"
    except ClientError as e:
        return f"{e.response['ResponseMetadata']['HTTPStatusCode']} {e.response['Error']['Code']}"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("target", choices=["seaweedfs", "r2"])
    parser.add_argument("file", type=Path)
    parser.add_argument("--leak-check", action="store_true")
    args = parser.parse_args()
    s3 = client(args.target)
    # SeaweedFS는 매번 새 버킷을 쓴다. 앞 실행의 CORS 설정이 남으면 cors_before가 기본값이 아니다.
    bucket = f"recording-poc-{uuid.uuid4().hex[:8]}" if args.target == "seaweedfs" else ENV["R2_BUCKET"]
    prefix = f"rc-be-01/{uuid.uuid4().hex}/"
    key = prefix + "final.mp4"
    sign = lambda k, seconds: s3.generate_presigned_url("get_object", Params={"Bucket": bucket, "Key": k}, ExpiresIn=seconds)
    if args.leak_check:
        return leak_check(s3, bucket, key, sign)
    if args.target == "seaweedfs":
        s3.create_bucket(Bucket=bucket)
    size = args.file.stat().st_size
    digest = hashlib.sha256(args.file.read_bytes()).hexdigest()
    try:
        started = time.perf_counter()
        s3.upload_file(str(args.file), bucket, key, ExtraArgs={"ContentType": "video/mp4", "Metadata": {"sha256": digest}},
                       Config=TransferConfig(multipart_threshold=8 * 2**20, multipart_chunksize=8 * 2**20, max_concurrency=4))
        record("upload_multipart", {"mb": round(size / 1e6, 1), "sec": round(time.perf_counter() - started, 2)})
        head = s3.head_object(Bucket=bucket, Key=key)
        record("head_object", {"size_match": head["ContentLength"] == size, "type": head["ContentType"], "metadata_match": head["Metadata"].get("sha256") == digest, "etag": head["ETag"]})
        body = s3.get_object(Bucket=bucket, Key=key)["Body"]
        got = hashlib.sha256()
        for chunk in body.iter_chunks(1 << 20):
            got.update(chunk)
        record("download_sha256_match", got.hexdigest() == digest)
        small = args.file.read_bytes()[:1_000_000]
        s3.put_object(Bucket=bucket, Key=prefix + "single.bin", Body=small)
        record("single_put_etag_is_md5", s3.head_object(Bucket=bucket, Key=prefix + "single.bin")["ETag"].strip('"') == hashlib.md5(small).hexdigest())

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

        for name, value in {"first": "bytes=0-99", "middle": f"bytes={size // 2}-{size // 2 + 99}", "suffix": "bytes=-100", "open_end": f"bytes={size - 50}-", "beyond_end": f"bytes={size}-"}.items():
            status, headers, answer = http(good, headers={"Range": value})
            expected = {"first": slice(0, 100), "middle": slice(size // 2, size // 2 + 100), "suffix": slice(size - 100, size), "open_end": slice(size - 50, size)}.get(name)
            same = answer == args.file.read_bytes()[expected] if expected else None
            record(f"range_{name}", [status, headers.get("Content-Range"), same])

        record("cors_before", http(good, headers={"Range": "bytes=0-9", "Origin": ORIGIN})[1].get("Access-Control-Allow-Origin"))
        rule = {"AllowedOrigins": [ORIGIN], "AllowedMethods": ["GET", "HEAD"], "AllowedHeaders": ["range"], "ExposeHeaders": ["Content-Range", "Content-Length", "ETag"], "MaxAgeSeconds": 60}
        record("put_bucket_cors", attempt(lambda: s3.put_bucket_cors(Bucket=bucket, CORSConfiguration={"CORSRules": [rule]})))
        for _ in range(15):  # 설정이 퍼질 시간을 준다
            if http(good, headers={"Range": "bytes=0-9", "Origin": ORIGIN})[1].get("Access-Control-Allow-Origin"):
                break
            time.sleep(2)
        record("cors_allowed_origin", http(good, headers={"Range": "bytes=0-9", "Origin": ORIGIN})[1])
        record("cors_other_origin", http(good, headers={"Range": "bytes=0-9", "Origin": "https://other.example"})[1].get("Access-Control-Allow-Origin"))
        status, headers, _ = http(good, "OPTIONS", {"Origin": ORIGIN, "Access-Control-Request-Method": "GET", "Access-Control-Request-Headers": "range"})
        record("cors_preflight", [status, headers.get("Access-Control-Allow-Origin")])

        short = sign(key, 5)
        before = http(short, headers={"Range": "bytes=0-9"})[0]
        time.sleep(8)
        status, _, answer = http(short, headers={"Range": "bytes=0-9"})
        record("expired_url", {"before": before, "after": status, "code": error_code(answer), "reissued": http(sign(key, 60), headers={"Range": "bytes=0-9"})[0]})
        browser_check(key, sign)

        upload = s3.create_multipart_upload(Bucket=bucket, Key=prefix + "partial.mp4")
        s3.upload_part(Bucket=bucket, Key=prefix + "partial.mp4", UploadId=upload["UploadId"], PartNumber=1, Body=args.file.read_bytes()[: 5 * 2**20])
        mine = lambda: len(s3.list_multipart_uploads(Bucket=bucket, Prefix=prefix).get("Uploads", []))
        hidden = "Contents" not in s3.list_objects_v2(Bucket=bucket, Prefix=prefix + "partial")
        found = mine()
        s3.abort_multipart_upload(Bucket=bucket, Key=prefix + "partial.mp4", UploadId=upload["UploadId"])
        record("incomplete_upload", {"hidden_from_object_list": hidden, "listed": found, "after_abort": mine()})

        s3.delete_object(Bucket=bucket, Key=key)
        status, _, answer = http(good)
        record("deleted_object_with_valid_url", [status, error_code(answer)])
        record("delete_again", attempt(lambda: s3.delete_object(Bucket=bucket, Key=key)))
    finally:
        cleanup(s3, bucket, prefix)
        if args.target == "seaweedfs":
            record("bucket_removed", attempt(lambda: s3.delete_bucket(Bucket=bucket)))
        out = ROOT / "data/results" / f"storage-{args.target}.json"
        out.write_text(redact(json.dumps(results, ensure_ascii=False, indent=1)), encoding="utf-8")


def browser_check(key, sign):
    """URL은 명령 인자가 아니라 표준 입력으로 넘긴다(프로세스 목록에 남지 않게)."""
    job = json.dumps({"origin": ORIGIN, "short": sign(key, 12), "long": sign(key, 300)})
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


def leak_check(s3, bucket, key, sign):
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
    done = subprocess.run(["node", str(ROOT / "scripts/play-url.mjs")], input=json.dumps({"origin": ORIGIN, "short": url, "long": url, "fail": True}),
                          capture_output=True, text=True, encoding="utf-8", timeout=120)
    text = stream.getvalue() + done.stdout + done.stderr
    signature = re.search(r"X-Amz-Signature=(\w+)", url).group(1)
    secrets = {"signature": signature, "signature_param": "X-Amz-Signature=", "access_key": s3._request_signer._credentials.access_key, "secret_key": s3._request_signer._credentials.secret_key}
    found = [name for name, value in secrets.items() if value in text]
    other = len(re.findall(r"Signature=[0-9a-f]{16}", text))
    root.removeHandler(handler)
    print(json.dumps({"log_chars": len(text), "debug_lines": text.count("\n"), "browser_failed": done.returncode != 0, "browser_error": redact(done.stderr.strip())[:300], "leaked": found, "raw_signatures": other}, ensure_ascii=False))
    raise SystemExit(1 if found or other else 0)


if __name__ == "__main__":
    try:
        main()
    except (ClientError, BotoCoreError, RuntimeError, OSError) as e:
        print(redact(f"실패: {type(e).__name__}: {e}"), file=sys.stderr)
        raise SystemExit(1) from None

#!/usr/bin/env python3
"""把 esa/functions/api.js 发布到阿里云 ESA 边缘函数。

用法：

    export ALIYUN_AK_ID=...
    export ALIYUN_AK_SECRET=...
    export OSS_BUCKET=...            # 存储桶（同步数据用）
    export OSS_ACCESS_KEY_ID=...     # 桶的读写子账号
    export OSS_ACCESS_KEY_SECRET=...
    export ANON_KEY=...              # App 内置的匿名 apikey
    export AUTH_SECRET=...           # 与线上一致，否则所有登录态失效
    export ADMIN_PASSWORD=...        # 可选：管理后台 /admin 的密码，仅注入哈希
    export AI_BASE_URL=https://...   # OpenAI 兼容的 base url，不带 /v1/chat/completions
    export AI_API_KEY=...            # 对话平台给的 key，只存在于这个函数里
    export AI_MODEL=...              # 例如 gpt-4o-mini
    python deploy.py

也可以只给 ALIYUN_AK_ID / ALIYUN_AK_SECRET / ANON_KEY，加 `--reuse-live`：
脚本会从线上当前生产版本代码里读取已注入的 bucket / OSS 子账号 / authSecret
并复用（不轮换登录态），只替换代码本身。

脚本做四件事，中途任何一步失败都会立刻停下：

1. 收集配置（或复用线上配置），生成/复用 AUTH_SECRET
2. 把配置注入代码副本里的 INJECTED_CONFIG
3. **上传前校验**：注入后的代码里不能出现密钥的明文第二处
4. 申请 staging 上传信息 → OSS PostObject 上传 → commit → 发布到生产
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import json
import os
import re
import sys
import urllib.request
import uuid

ROUTINE = os.environ.get("ROUTINE_NAME", "").strip() or "campuslink-api"
ENDPOINT = "esa.cn-hangzhou.aliyuncs.com"

FUNCTIONS_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "functions")
ENTRY_FILE = "api.js"


def fail(msg: str) -> None:
    print(f"[deploy] 失败：{msg}", file=sys.stderr)
    raise SystemExit(1)


def require_env(name: str) -> str:
    v = os.environ.get(name, "").strip()
    if not v:
        fail(f"缺少环境变量 {name}")
    return v


def make_client():
    try:
        from alibabacloud_esa20240910.client import Client
        from alibabacloud_tea_openapi import models as open_api_models
    except ImportError:
        fail(
            "缺少阿里云 SDK。安装：\n"
            "  pip install alibabacloud_esa20240910 alibabacloud_tea_openapi"
        )
    return Client(
        open_api_models.Config(
            access_key_id=require_env("ALIYUN_AK_ID"),
            access_key_secret=require_env("ALIYUN_AK_SECRET"),
            endpoint=ENDPOINT,
        )
    )


def read_live_config(c) -> dict:
    """从线上当前生产版本代码里读出已注入的 INJECTED_CONFIG。"""
    from alibabacloud_esa20240910 import models as m

    try:
        info = c.get_routine(m.GetRoutineRequest(name=ROUTINE))
        envs = getattr(info.body, "envs", None) or []
        version = None
        for env in envs:
            if getattr(env, "env", "") == "production":
                deploy = getattr(env, "code_deploy", None)
                versions = getattr(deploy, "code_versions", None) or []
                if versions:
                    version = versions[0].code_version
        if not version:
            fail("线上没有生产版本，无法 --reuse-live")
        resp = c.get_routine_code_version(
            m.GetRoutineCodeVersionRequest(name=ROUTINE, code_version=version)
        )
        raw = resp.body.routine_code
        # 线上代码可能是 base64，也可能是明文；两种都兼容
        src = None
        try:
            decoded = base64.b64decode(raw, validate=True).decode("utf-8")
            if "const INJECTED_CONFIG" in decoded:
                src = decoded
        except Exception:  # noqa: BLE001
            pass
        if src is None:
            src = str(raw)
        if "const INJECTED_CONFIG" not in src:
            fail("线上代码里找不到 INJECTED_CONFIG")
        # 用 raw_decode 从 `const INJECTED_CONFIG = ` 之后解析一个完整 JSON 对象，
        # 不受值里是否含 `}` 影响
        marker = "const INJECTED_CONFIG = "
        idx = src.find(marker)
        obj_text = src[idx + len(marker):]
        cfg, _ = json.JSONDecoder().raw_decode(obj_text)
        return cfg
    except SystemExit:
        raise
    except Exception as e:  # noqa: BLE001
        fail(f"读取线上配置失败：{e}")
        return {}


def build_config(rotate_auth_secret: bool, reuse_live: bool, c=None) -> dict:
    """收集注入配置。AI 相关的键只在这里出现一次，之后只在内存里。"""
    cfg: dict = {}
    if reuse_live:
        cfg.update(read_live_config(c))

    # 环境变量优先；--reuse-live 时未给的项沿用线上值
    for env_name, key in (
        ("OSS_BUCKET", "bucket"),
        ("OSS_ACCESS_KEY_ID", "accessKeyId"),
        ("OSS_ACCESS_KEY_SECRET", "accessKeySecret"),
        ("OSS_REGION", "region"),
        ("OSS_ENDPOINT", "endpoint"),
        ("ANON_KEY", "anonKey"),
    ):
        v = os.environ.get(env_name, "").strip()
        if v:
            cfg[key] = v
        elif not reuse_live:
            cfg[key] = require_env(env_name)

    for key in ("bucket", "accessKeyId", "accessKeySecret", "anonKey", "region", "endpoint"):
        if not cfg.get(key):
            fail(f"缺少配置项 {key}（可用环境变量或 --reuse-live 提供）")

    ai_base = os.environ.get("AI_BASE_URL", "").strip()
    ai_key = os.environ.get("AI_API_KEY", "").strip()
    if ai_base or ai_key:
        # 只配一半比不配更糟：probe 会显示 hasApiKey=true 但请求必然失败
        if not (ai_base and ai_key):
            fail("AI_BASE_URL 与 AI_API_KEY 必须同时配置")
        cfg["aiBaseUrl"] = ai_base
        cfg["aiApiKey"] = ai_key
        model = os.environ.get("AI_MODEL", "").strip()
        if model:
            cfg["aiModel"] = model
        for env_name, key in (
            ("AI_DAILY_QUOTA", "aiDailyQuota"),
            ("AI_GLOBAL_DAILY_TOKENS", "aiGlobalDailyTokens"),
            ("AI_AUTH_MODE", "aiAuthMode"),
        ):
            v = os.environ.get(env_name, "").strip()
            if v:
                cfg[key] = v

    auth_secret = os.environ.get("AUTH_SECRET", "").strip()
    if rotate_auth_secret:
        import secrets

        cfg["authSecret"] = secrets.token_urlsafe(48)
        print("[deploy] 已轮换 AUTH_SECRET（旧登录态全部失效）")
    elif auth_secret:
        cfg["authSecret"] = auth_secret
    elif not cfg.get("authSecret"):
        fail(
            "需要 AUTH_SECRET，或加 --reuse-live 复用线上配置，或加 --rotate-auth-secret 轮换。\n"
            "注意：轮换会把所有已登录用户踢下线。"
        )

    # 管理后台密码：源码只保留哈希与盐，明文密码不进代码、不进 OSS。
    admin_password = os.environ.get("ADMIN_PASSWORD", "").strip()
    if admin_password:
        if len(admin_password) < 12:
            fail("ADMIN_PASSWORD 至少需要 12 个字符")
        import secrets

        cfg["adminPasswordSalt"] = secrets.token_hex(16)
        cfg["adminPasswordIter"] = 10000
        cfg["adminPasswordHash"] = hashlib.pbkdf2_hmac(
            "sha256", admin_password.encode(), bytes.fromhex(cfg["adminPasswordSalt"]), 10000
        ).hex()
        print("[deploy] 已注入 ADMIN_PASSWORD 哈希；明文不会写入代码")
    elif not reuse_live and not cfg.get("adminPasswordHash"):
        print("[deploy] 提示：未设置 ADMIN_PASSWORD，管理后台登录不可用")
    return cfg


def render_source(cfg: dict) -> str:
    """把配置写进代码副本的 INJECTED_CONFIG。"""
    src_path = os.path.join(FUNCTIONS_DIR, ENTRY_FILE)
    with open(src_path, encoding="utf-8") as f:
        src = f.read()

    marker = "const INJECTED_CONFIG = {}"
    if marker not in src:
        fail(f"{ENTRY_FILE} 里找不到 `{marker}`，无法注入配置")

    payload = json.dumps(cfg, ensure_ascii=False)
    src = src.replace(marker, f"const INJECTED_CONFIG = {payload}", 1)
    return src


def assert_no_secret_leak(src: str, cfg: dict) -> None:
    """上传前最后一道闸：key 可以出现在 INJECTED_CONFIG 里，但绝不能有第二处。"""
    secrets = {}
    for key in ("aiApiKey", "accessKeySecret", "anonKey", "authSecret"):
        v = cfg.get(key)
        if v:
            secrets[key] = v

    for name, value in secrets.items():
        occurrences = src.count(value)
        if occurrences == 0:
            fail(f"{name} 没有出现在注入结果里，注入逻辑可能失效了")
        if occurrences > 1:
            fail(
                f"{name} 在源码里出现了 {occurrences} 次（应为 1 次，只在 INJECTED_CONFIG）。"
                "请检查是否把它写进了注释、日志或错误信息"
            )

    ai_key = cfg.get("aiApiKey")
    if ai_key:
        for line_no, line in enumerate(src.splitlines(), 1):
            if ai_key in line and "INJECTED_CONFIG" not in line:
                fail(f"AI_API_KEY 出现在第 {line_no} 行，只允许出现在 INJECTED_CONFIG 行")


def _post_multipart(url: str, fields: dict, file_field: str, filename: str, file_bytes: bytes) -> str:
    boundary = "----campuslink" + uuid.uuid4().hex
    parts = []
    for k, v in fields.items():
        parts.append(
            f"--{boundary}\r\nContent-Disposition: form-data; name=\"{k}\"\r\n\r\n{v}\r\n".encode("utf-8")
        )
    parts.append(
        (
            f"--{boundary}\r\nContent-Disposition: form-data; name=\"{file_field}\"; "
            f"filename=\"{filename}\"\r\nContent-Type: application/javascript\r\n\r\n"
        ).encode("utf-8")
    )
    parts.append(file_bytes)
    parts.append(f"\r\n--{boundary}--\r\n".encode("utf-8"))
    body = b"".join(parts)
    req = urllib.request.Request(
        url,
        data=body,
        method="POST",
        headers={"Content-Type": f"multipart/form-data; boundary={boundary}"},
    )
    with urllib.request.urlopen(req, timeout=60) as resp:
        return resp.read().decode("utf-8", errors="replace")


def upload_and_publish(c, src: str, description: str) -> str:
    """上传代码副本并发布到生产，返回线上版本号。"""
    from alibabacloud_esa20240910 import models as m

    # 1) 申请 staging 上传信息（OSS PostObject 表单）
    info = c.get_routine_staging_code_upload_info(
        m.GetRoutineStagingCodeUploadInfoRequest(name=ROUTINE, code_description=description)
    )
    post = info.body.oss_post_config or {}
    url = post.get("Url")
    if not url:
        fail(f"未拿到 staging 上传地址（字段：{sorted(post.keys())}）")
    fields = {}
    for k, v in post.items():
        if k == "Url":
            continue
        # OSS PostObject 要求小写 x-oss-security-token；SDK 可能返回驼峰
        if k in ("XOssSecurityToken", "x-oss-security-token"):
            if not v:
                continue
            fields["x-oss-security-token"] = v
            continue
        fields[k] = v
    if not fields.get("OSSAccessKeyId") or not fields.get("policy") or not fields.get("Signature"):
        fail(f"staging 上传表单缺字段（现有：{sorted(fields.keys())}）")
    # OSS PostObject 要求 file 字段放最后（_post_multipart 已保证）
    resp_text = _post_multipart(url, fields, "file", ENTRY_FILE, src.encode("utf-8"))
    print(f"[deploy] staging 上传完成：{resp_text[:160]}")

    # 2) 提交 staging 代码，得到新版本号
    committed = c.commit_routine_staging_code(
        m.CommitRoutineStagingCodeRequest(name=ROUTINE, code_description=description)
    )
    version = getattr(committed.body, "code_version", None)
    if not version:
        fail(f"commit 未返回版本号：{committed.body}")

    # 3) 发布到生产
    c.publish_routine_code_version(
        m.PublishRoutineCodeVersionRequest(name=ROUTINE, code_version=str(version), env="production")
    )
    return str(version)


def main() -> None:
    ap = argparse.ArgumentParser(description="发布 CampusLink 边缘函数")
    ap.add_argument(
        "--rotate-auth-secret",
        action="store_true",
        help="轮换 AUTH_SECRET（会让所有已登录用户需要重新登录）",
    )
    ap.add_argument(
        "--reuse-live",
        action="store_true",
        help="复用线上当前版本的 bucket / OSS 子账号 / authSecret，仅替换代码",
    )
    ap.add_argument(
        "--dry-run",
        action="store_true",
        help="只做配置检查与注入校验，不真的上传",
    )
    ap.add_argument(
        "--description",
        default="campuslink quiz sync",
        help="代码版本描述",
    )
    args = ap.parse_args()

    c = None
    if args.reuse_live or not args.dry_run:
        c = make_client()

    cfg = build_config(args.rotate_auth_secret, args.reuse_live, c)
    src = render_source(cfg)
    assert_no_secret_leak(src, cfg)
    print(f"[deploy] 配置检查通过：注入 {len(cfg)} 项（{', '.join(sorted(cfg))}），无密钥泄漏")

    if args.dry_run:
        print("[deploy] --dry-run：跳过上传")
        return

    version = upload_and_publish(c, src, args.description)
    print(f"[deploy] 已发布 {ROUTINE} 版本 {version} 到 production")

    if "aiApiKey" in cfg:
        print("[deploy] AI 代理已配置")
    else:
        print("[deploy] 未配置 AI（AI_BASE_URL / AI_API_KEY 都为空）")


if __name__ == "__main__":
    main()

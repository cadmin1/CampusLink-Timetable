"""清理 OSS 里的**测试账号**（运维脚本，放在 scripts/ 供日后使用）：只删白名单前缀，真实账号一律不碰。

上一版直接用"桶里所有 acct/ 都删"，把真实用户账号一起删了。
教训：清理脚本必须**正向白名单**，默认什么都不删。

用法：
  python cleanup_accounts.py            # 列出候选并删除
  python cleanup_accounts.py --dry-run  # 只列，不删
"""
import json
import os
import sys

import oss2

BUCKET = os.environ["CAMPUSLINK_OSS_BUCKET"]
ENDPOINT = os.environ.get("CAMPUSLINK_OSS_ENDPOINT", "https://oss-cn-hangzhou.aliyuncs.com")

# 只有邮箱**以这些前缀开头**的账号才算测试账号。
# 新增测试账号时在这里登记；没登记的不会被清理 —— 宁可漏删，不可误删。
TEST_PREFIXES = (
    "schedtest",
    "weektest",
    "todotest",
    "importtest",
    "synctest",
    "uittest",
)

# 明确保护名单：即使命中前缀也不删。
# 真实账号不写死在代码里，从环境变量读（多个用逗号分隔）。
PROTECT_EMAILS = {
    e.strip() for e in os.environ.get("CAMPUSLINK_PROTECT_EMAILS", "").split(",") if e.strip()
}

auth = oss2.Auth(os.environ["ALIYUN_AK_ID"], os.environ["ALIYUN_AK_SECRET"])
b = oss2.Bucket(auth, ENDPOINT, BUCKET)

dry = "--dry-run" in sys.argv

objs = [o.key for o in oss2.ObjectIterator(b, max_keys=1000)]
accts = [k for k in objs if k.startswith("acct/")]
data_keys = [k for k in objs if k.startswith("data/")]

print(f"桶内对象 {len(objs)} 个：账号 {len(accts)} 个、数据 {len(data_keys)} 个\n")

kept, targets = [], []
for key in accts:
    try:
        info = json.loads(b.get_object(key).read().decode("utf-8"))
    except Exception as e:  # noqa: BLE001
        print(f"  读取失败 {key}: {e}")
        continue
    email = str(info.get("email", ""))
    uid = str(info.get("id", ""))
    local = email.split("@")[0]
    is_test = any(local.startswith(p) for p in TEST_PREFIXES)
    if is_test and email not in PROTECT_EMAILS:
        targets.append((key, uid, email, info.get("created_at", "")))
    else:
        kept.append(email)

if kept:
    print("保留（非测试账号，不动）：")
    for e in kept:
        print("  ", e)
    print()

if not targets:
    print("没有匹配的测试账号，什么都不做。")
    sys.exit(0)

print(f"待删除的测试账号 {len(targets)} 个：")
removed = 0
for key, uid, email, created in targets:
    dk = [k for k in data_keys if k.startswith(f"data/{uid}/")]
    print(f"  {email:44s} uid={uid[:8]}… 数据 {len(dk)} 个 建于 {created}")
    if dry:
        continue
    for k in dk:
        b.delete_object(k)
    b.delete_object(key)
    removed += 1

print()
if dry:
    print("（dry-run，未删除）")
else:
    left = [o.key for o in oss2.ObjectIterator(b, max_keys=1000)]
    print(f"已删除 {removed} 个测试账号；桶内剩余 {len(left)} 个对象")
    for k in left:
        print("  ", k)

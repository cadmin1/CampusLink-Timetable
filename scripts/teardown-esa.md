# 下线 api.example.edu 边缘函数（如需）

如果决定不用边缘函数方案，按下面顺序清理，避免留下一个半可用的接口。

需要环境变量：`ALIYUN_AK_ID` / `ALIYUN_AK_SECRET`（建议用做完就删的临时 RAM 子账号）。

```python
import os
from alibabacloud_esa20240910 import models as m
from alibabacloud_esa20240910.client import Client
from alibabacloud_tea_openapi import models as open_api_models

SITE_ID = int(os.environ["ESA_SITE_ID"])          # 站点 ID
ROUTE_CONFIG_ID = int(os.environ["ESA_ROUTE_ID"])  # 路由 ConfigId
RECORD_ID = int(os.environ["ESA_RECORD_ID"])       # DNS 记录 ID
ROUTINE = "<ROUTINE_NAME>"

c = Client(open_api_models.Config(
    access_key_id=os.environ["ALIYUN_AK_ID"],
    access_key_secret=os.environ["ALIYUN_AK_SECRET"],
    endpoint="esa.cn-hangzhou.aliyuncs.com",
))

# 1) 删路由
c.delete_routine_route(m.DeleteRoutineRouteRequest(site_id=SITE_ID, config_id=ROUTE_CONFIG_ID))
# 2) 删 DNS 记录
c.delete_record(m.DeleteRecordRequest(site_id=SITE_ID, record_id=RECORD_ID))
# 3) 删函数（KV 数据会保留，需另行清理命名空间）
c.delete_routine(m.DeleteRoutineRequest(name=ROUTINE))
```

## 关于 KV 里的数据

删除函数不会删命名空间 `campuslink` 里的数据。若要清空：

```python
# 逐个 key 删除（没有 list 能力，只能按已知 key 删）
c.delete_kv(m.DeleteKvRequest(namespace="campuslink", key="usr_xxx"))
# 或整空间删除
c.delete_kv_namespace(m.DeleteKvNamespaceRequest(namespace="campuslink"))
```

## 安全提醒

本次部署使用的是**主账号 AccessKey**（`acs:ram::...:root`）。
请在部署完成后立刻：

1. RAM 控制台 → 用户 → 禁用并删除这把 AccessKey
2. 后续改用子账号 + 最小权限策略
   （`esa:*` 里只给需要的 Action，或至少只给 `esa:CreateRoutineRoute` 等）

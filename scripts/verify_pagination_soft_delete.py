#!/usr/bin/env python
"""分页与商品软删除联调：需要后端已启动（默认 http://localhost:8084）。

用法：
    python scripts/verify_pagination_soft_delete.py
        -> 自动注册一个买家账号，验证订单分页与页签计数。
    MALL_TOKEN=<管理员 token> python scripts/verify_pagination_soft_delete.py
        -> 额外验证管理端三张列表分页、商品软删除与统计口径。

脚本不写死任何账号密码；管理员 token 由调用方传入。
"""
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = os.environ.get("MALL_BASE", "http://localhost:8084/api")
passed = 0
failed = 0


def call(method, path, token=None, body=None):
    data = json.dumps(body).encode("utf-8") if body is not None else None
    request = urllib.request.Request(BASE + path, data=data, method=method)
    request.add_header("Content-Type", "application/json")
    if token:
        request.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(request, timeout=20) as response:
            return response.status, json.loads(response.read().decode("utf-8"))
    except urllib.error.HTTPError as error:
        raw = error.read().decode("utf-8") or "{}"
        try:
            return error.code, json.loads(raw)
        except json.JSONDecodeError:
            return error.code, {"message": raw}


def check(name, ok, detail=""):
    global passed, failed
    if ok:
        passed += 1
        print("  PASS  " + name)
    else:
        failed += 1
        print("  FAIL  " + name + (("  -> " + str(detail)) if detail else ""))


def code(body, http_status):
    """业务码优先：本项目统一返回 HTTP 200 + Result.code，权限与业务错误都在 code 里。"""
    return body.get("code", 0 if http_status == 200 else http_status)


def page(path, token):
    http_status, body = call("GET", path, token)
    return code(body, http_status), (body.get("data") or {})


def buyer_token():
    name = "pg%d" % int(time.time())
    password = "Passw0rd!"
    status, body = call("POST", "/auth/register",
                        body={"username": name, "password": password, "nickname": name})
    if status != 200 or body.get("code") != 0:
        sys.exit("注册联调账号失败: %s" % body)
    status, body = call("POST", "/auth/login", body={"username": name, "password": password})
    if status != 200 or body.get("code") != 0:
        sys.exit("登录联调账号失败: %s" % body)
    return body["data"]["token"]


def check_order_paging(token):
    print("[1] 我的订单分页")
    status, data = page("/orders?page=1&size=2", token)
    check("接口返回成功", status == 0, status)
    check("返回 records 与 total", "records" in data and "total" in data, data)
    check("每页条数不超过 size=2", len(data.get("records") or []) <= 2, len(data.get("records") or []))
    check("size 回显为 2", data.get("size") == 2, data.get("size"))
    check("page 回显为 1", data.get("page") == 1, data.get("page"))

    status, data = page("/orders?page=1&size=999", token)
    check("size 超上限收敛到 50", data.get("size") == 50, data.get("size"))

    status, data = page("/orders?page=1&size=10&status=CANCELLED", token)
    records = data.get("records") or []
    check("状态过滤只返回该状态", all(item.get("status") == "CANCELLED" for item in records), records[:1])


def check_order_summary(token):
    print("[2] 订单页签计数")
    http_status, body = call("GET", "/orders/summary", token)
    counts = body.get("data") or {}
    check("接口返回成功", code(body, http_status) == 0, body)
    check("包含 ALL", "ALL" in counts, counts)
    check("ALL 等于各状态之和",
          counts.get("ALL") == sum(value for key, value in counts.items() if key != "ALL"), counts)

    status, data = page("/orders?page=1&size=1", token)
    check("汇总总数与分页 total 一致", counts.get("ALL") == data.get("total"), (counts.get("ALL"), data.get("total")))


def check_admin_lists(token):
    print("[3] 管理端三张列表分页")
    for path, label in (("/admin/users?page=1&size=2", "用户"),
                        ("/admin/products?page=1&size=2", "商品"),
                        ("/admin/orders?page=1&size=2", "订单")):
        status, data = page(path, token)
        if status == 403:
            print("  SKIP  " + label + "：当前令牌不是管理员")
            return False
        check(label + " 列表返回分页结构", status == 0 and "records" in data and "total" in data, (status, data))
        check(label + " 列表每页不超过 2 条", len(data.get("records") or []) <= 2, len(data.get("records") or []))

    status, data = page("/admin/users?page=1&size=2&keyword=zzz_no_such_user", token)
    check("用户关键词过滤生效", data.get("total") == 0, data.get("total"))

    status, data = page("/seller/orders?page=1&size=2", token)
    check("商家订单列表同样分页", status != 500, status)
    return True


def check_soft_delete(token):
    print("[4] 商品软删除")
    name = "软删验证商品%d" % int(time.time())
    http_status, body = call("POST", "/products", token,
                             body={"name": name, "categoryId": 1, "brand": "TEST", "description": "联调用",
                                   "mainImage": "", "price": 9.9, "stock": 5})
    created = (body.get("data") or {}).get("id")
    check("商品创建成功", code(body, http_status) == 0 and created is not None, body)
    if created is None:
        print("  SKIP  商品未创建，跳过软删链路")
        return

    curl_status, curl_body = call("PUT", "/products/%d/status?value=1" % created, token)
    check("新商品上架成功", code(curl_body, curl_status) == 0, curl_body)

    http_status, body = call("GET", "/products/%d" % created, None)
    check("删除前详情可访问", code(body, http_status) == 0, body)

    http_status, body = call("GET", "/admin/dashboard", token)
    before = (body.get("data") or {}).get("products")
    check("能读到平台商品数", code(body, http_status) == 0 and before is not None, body)

    http_status, body = call("DELETE", "/products/%d" % created, token)
    check("删除接口返回成功", code(body, http_status) == 0, body)

    http_status, body = call("GET", "/products/%d" % created, None)
    check("删除后详情 404", code(body, http_status) == 404, body)

    keyword = urllib.parse.quote(name)
    _, data = page("/products?page=1&size=10&keyword=" + keyword, None)
    check("删除后不再出现在商品列表", (data.get("total") or 0) == 0, data.get("total"))

    http_status, body = call("GET", "/admin/dashboard", token)
    after = (body.get("data") or {}).get("products")
    check("平台商品数随之减少 1", code(body, http_status) == 0 and after == before - 1, (before, after))


def check_after_sale_refund_no(token):
    print("[5] 售后列表带退款单号字段")
    http_status, body = call("GET", "/after-sales/review", token)
    if code(body, http_status) == 403:
        print("  SKIP  当前令牌无售后审核权限")
        return
    records = body.get("data") or []
    check("接口返回数组", code(body, http_status) == 0 and isinstance(records, list), body)
    if records:
        # 无退款的售后单（换货/被拒）refundNo 为 null，序列化时可能被省略，属正常
        check("售后列表已带 refundNo 字段", any("refundNo" in item for item in records), records[0])
        approved = [item for item in records if item.get("status") == "APPROVED" and item.get("type") in ("REFUND", "RETURN")]
        if approved:
            check("已通过的退款单能看到单号", any(item.get("refundNo") for item in approved), approved[0])
        else:
            print("  SKIP  没有已通过的退款类售后单，无法验证单号回填")


def main():
    token = os.environ.get("MALL_TOKEN") or buyer_token()
    check_order_paging(token)
    check_order_summary(token)
    allowed = check_admin_lists(token)
    if allowed:
        check_soft_delete(token)
        check_after_sale_refund_no(token)
    print("\n结果：%d 项通过，%d 项失败" % (passed, failed))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

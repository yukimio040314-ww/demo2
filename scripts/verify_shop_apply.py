#!/usr/bin/env python
"""店铺入驻联调：需要后端已启动，并传入管理员令牌。

用法：
    MALL_ADMIN_TOKEN=... python scripts/verify_shop_apply.py

链路：买家提交开店申请 → 重复提交被拦 → 审核前没有商家权限 → 管理员通过
      → 同一令牌立即获得商家权限（鉴权每次读库，不需要重新登录）
      → 重复审核被拦 → 另一个买家被拒后可重新申请。
脚本会在演示库留下两个测试账号与两条店铺记录。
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


def code(body, http_status):
    return body.get("code", 0 if http_status == 200 else http_status)


def check(name, ok, detail=""):
    global passed, failed
    if ok:
        passed += 1
        print("  PASS  " + name)
    else:
        failed += 1
        print("  FAIL  " + name + (("  -> " + str(detail)) if detail else ""))


def register(prefix):
    name = prefix + str(int(time.time() * 1000))[-8:]
    password = "Passw0rd!"
    status, body = call("POST", "/auth/register",
                        body={"username": name, "password": password, "nickname": name})
    if code(body, status) != 0:
        sys.exit("注册 %s 失败: %s" % (name, body))
    status, body = call("POST", "/auth/login", body={"username": name, "password": password})
    if code(body, status) != 0:
        sys.exit("登录 %s 失败: %s" % (name, body))
    return name, body["data"]["token"]


def main():
    admin = os.environ.get("MALL_ADMIN_TOKEN")
    if not admin:
        sys.exit("需要 MALL_ADMIN_TOKEN")

    buyer_name, buyer = register("shopbuyer")
    other_name, other = register("shopother")

    print("[1] 首次申请")
    status, body = call("GET", "/shop/mine", buyer)
    data = body.get("data") or {}
    check("未申请时 shop 为空", code(body, status) == 0 and data.get("shop") is None, data)
    check("初始身份是买家", data.get("role") == "BUYER", data.get("role"))

    status, body = call("POST", "/shop/apply", buyer,
                        body={"name": "联调便利店" + buyer_name[-4:], "description": "联调用的店铺"})
    applied = body.get("data") or {}
    check("申请提交成功", code(body, status) == 0, body)
    check("申请状态为待审核", (applied.get("shop") or {}).get("status") == "PENDING", applied)
    shop_id = (applied.get("shop") or {}).get("id")

    status, body = call("POST", "/shop/apply", buyer, body={"name": "重复申请", "description": None})
    check("审核中不允许重复提交", code(body, status) != 0, body)

    print("[2] 审核前没有商家权限")
    status, body = call("GET", "/products/seller/mine", buyer)
    check("普通买家不能进商家接口", code(body, status) == 403, body)

    print("[3] 管理员审核")
    status, body = call("GET", "/admin/shops?page=1&size=20", admin)
    records = (body.get("data") or {}).get("records") or []
    found = next((item for item in records if item.get("id") == shop_id), None)
    check("管理端能看到申请", code(body, status) == 0 and found is not None, body.get("code"))
    check("列表带申请人 ID", found is not None and found.get("sellerId"), found)

    query = urllib.parse.urlencode({"approved": "true", "remark": "资料齐全"})
    status, body = call("POST", "/admin/shops/%d/audit?%s" % (shop_id, query), admin)
    check("审核通过", code(body, status) == 0, body)

    status, body = call("GET", "/shop/mine", buyer)
    data = body.get("data") or {}
    check("店铺状态变为已开通", (data.get("shop") or {}).get("status") == "ACTIVE", data)
    check("账号角色已升级为商家", data.get("role") == "SELLER", data.get("role"))

    print("[4] 同一令牌立即获得商家权限")
    status, body = call("GET", "/products/seller/mine", buyer)
    check("旧令牌可直接访问商家接口", code(body, status) == 0, body)
    status, body = call("POST", "/products", buyer, {
        "name": "开店后首件商品" + buyer_name[-4:], "categoryId": 1, "brand": "TEST",
        "description": "验证升级后能发品", "mainImage": "", "price": 39.90, "stock": 5
    })
    check("升级后可以创建商品", code(body, status) == 0, body)

    status, body = call("POST", "/admin/shops/%d/audit?%s" % (shop_id, query), admin)
    check("重复审核被拦", code(body, status) != 0, body)

    print("[5] 拒绝后可重新申请")
    status, body = call("POST", "/shop/apply", other, body={"name": "另一家店", "description": None})
    other_shop = (body.get("data") or {}).get("shop") or {}
    check("第二个买家申请成功", code(body, status) == 0, body)

    query = urllib.parse.urlencode({"approved": "false", "remark": "资料不全"})
    status, body = call("POST", "/admin/shops/%d/audit?%s" % (other_shop.get("id"), query), admin)
    check("审核拒绝", code(body, status) == 0, body)

    status, body = call("GET", "/shop/mine", other)
    data = body.get("data") or {}
    check("被拒后状态为 REJECTED", (data.get("shop") or {}).get("status") == "REJECTED", data)
    check("被拒后角色仍是买家", data.get("role") == "BUYER", data.get("role"))
    check("带出拒绝原因", (data.get("shop") or {}).get("auditRemark") == "资料不全", data)

    status, body = call("POST", "/shop/apply", other, body={"name": "另一家店（改名）", "description": "补充资料"})
    data = body.get("data") or {}
    check("被拒后可以重新申请", code(body, status) == 0 and (data.get("shop") or {}).get("status") == "PENDING", body)
    check("重新申请复用同一条记录", (data.get("shop") or {}).get("id") == other_shop.get("id"),
          ((data.get("shop") or {}).get("id"), other_shop.get("id")))

    print("\n结果：%d 项通过，%d 项失败" % (passed, failed))
    print("测试数据：买家 %s / %s，店铺 %s / %s，如需清理请手动删除" %
          (buyer_name, other_name, shop_id, other_shop.get("id")))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

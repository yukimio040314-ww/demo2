#!/usr/bin/env python3
"""并发安全巡检：库存不超卖、优惠券不超发、限领不误杀。

脚本自建商品/优惠券/测试用户，跑完自动清理（商品硬删除，订单/券/用户一并清除）。
用法：python scripts/concurrency_check.py
"""

import concurrent.futures
import json
import os
import random
import string
import subprocess
import sys
import time
import urllib.error
import urllib.request

BASE = os.environ.get("BASE_URL", "http://127.0.0.1:8084").rstrip("/")
DB = os.environ.get("MALL_DB", "mall")
MYSQL = os.environ.get("MYSQL_CLI", "mysql")
MYSQL_USER = os.environ.get("MYSQL_USERNAME", "root")
MYSQL_PASSWORD = os.environ.get("MYSQL_PASSWORD", "root")
CASES = []


def http(method, path, body=None, token=None):
    data = json.dumps(body).encode("utf-8") if body is not None else None
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    request = urllib.request.Request(BASE + path, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            payload = response.read().decode("utf-8")
    except urllib.error.HTTPError as error:
        payload = error.read().decode("utf-8", "replace")
    except Exception as error:  # noqa: BLE001
        return {"code": -1, "message": str(error)}
    try:
        return json.loads(payload) if payload else {}
    except json.JSONDecodeError:
        return {"code": -2, "message": payload[:200]}


def record(group, name, expected, actual):
    ok = actual == expected
    CASES.append((group, name, expected, actual, ok))
    print("  [%s] %-40s expect=%-6s actual=%-6s" % ("PASS" if ok else "FAIL", name, expected, actual))


def sql(statement):
    result = subprocess.run([MYSQL, "-u" + MYSQL_USER, "-p" + MYSQL_PASSWORD,
                             "--default-character-set=utf8mb4", "-N", "-B", "-e", statement, DB],
                            capture_output=True, text=True, encoding="utf-8")
    if result.returncode != 0:
        raise SystemExit("SQL 失败: %s\n%s" % (statement, result.stderr))
    return [line.split("\t") for line in result.stdout.strip().splitlines() if line]


def scalar(statement):
    rows = sql(statement)
    return rows[0][0] if rows else None


def random_name(prefix):
    return prefix + "".join(random.choice(string.ascii_lowercase) for _ in range(6))


def run():
    if http("GET", "/api/health").get("code") != 0:
        raise SystemExit("后端未就绪")

    seller_token = (http("POST", "/api/auth/login", {"username": "seller", "password": "123456"})
                    .get("data") or {}).get("token")
    username = random_name("ccbuyer")
    http("POST", "/api/auth/register", {"username": username, "password": "ccpass123", "nickname": "并发测试"})
    token = (http("POST", "/api/auth/login", {"username": username, "password": "ccpass123"})
             .get("data") or {}).get("token")
    if not seller_token or not token:
        raise SystemExit("登录失败")
    user_id = scalar("SELECT id FROM sys_user WHERE username='%s'" % username)
    address = http("POST", "/api/users/addresses",
                   {"receiver": "并发", "phone": "13900002222", "province": "上海市", "city": "上海市",
                    "district": "徐汇区", "detail": "并发测试地址", "defaultAddress": True}, token)
    address_id = (address.get("data") or {}).get("id")

    # ---------- 1. 库存不超卖 ----------
    print("\n== 1. 库存并发扣减 ==")
    product = http("POST", "/api/products", {
        "name": "并发测试商品-" + random_name(""), "categoryId": 1, "brand": "TEST",
        "description": "并发测试用", "price": 10.00, "stock": 1}, seller_token).get("data") or {}
    product_id = product.get("id")
    if not product_id:
        raise SystemExit("创建测试商品失败")
    http("PUT", "/api/products/%d/status?value=1" % product_id, None, seller_token)

    def place(index):
        return http("POST", "/api/orders", {
            "requestNo": "cc-%d-%d" % (product_id, index), "addressId": address_id,
            "productId": product_id, "quantity": 1}, token).get("code")

    with concurrent.futures.ThreadPoolExecutor(max_workers=5) as pool:
        codes = list(pool.map(place, range(5)))
    success = codes.count(0)
    record("库存", "并发 5 单仅 1 单成功", 1, success)
    record("库存", "库存不会为负", "0", scalar("SELECT stock FROM product WHERE id=%d" % product_id))
    record("库存", "只落 1 条待支付订单", 1,
           int(scalar("SELECT COUNT(*) FROM trade_order WHERE status='PENDING_PAYMENT' "
                      "AND id IN (SELECT order_id FROM order_item WHERE product_id=%d)" % product_id)))

    # ---------- 2. 券不超发 ----------
    print("\n== 2. 优惠券并发领取 ==")
    now = time.strftime("%Y-%m-%dT%H:%M:%S")
    end = time.strftime("%Y-%m-%dT%H:%M:%S", time.localtime(time.time() + 86400))
    coupon = http("POST", "/api/seller/coupons", {
        "name": "并发券-" + random_name(""), "thresholdAmount": 1.00, "discountAmount": 1.00,
        "totalQuantity": 2, "perUserLimit": 5, "startAt": now, "endAt": end}, seller_token).get("data") or {}
    coupon_id = coupon.get("id")
    if not coupon_id:
        raise SystemExit("创建测试券失败")

    # 多个用户并发抢 2 张
    tokens = []
    names = []
    for index in range(5):
        name = random_name("ccclaim")
        names.append(name)
        http("POST", "/api/auth/register", {"username": name, "password": "ccpass123", "nickname": "抢券"})
        tokens.append((http("POST", "/api/auth/login",
                            {"username": name, "password": "ccpass123"}).get("data") or {}).get("token"))

    def claim(claim_token):
        return http("POST", "/api/coupons/%d/claim" % coupon_id, {}, claim_token).get("code")

    with concurrent.futures.ThreadPoolExecutor(max_workers=5) as pool:
        claim_codes = list(pool.map(claim, tokens))
    record("券", "并发 5 人抢 2 张仅 2 人成功", 2, claim_codes.count(0))
    record("券", "领取数不超过总量", "2",
           scalar("SELECT claimed_quantity FROM coupon WHERE id=%d" % coupon_id))
    record("券", "实际发放数等于总量", 2,
           int(scalar("SELECT COUNT(*) FROM user_coupon WHERE coupon_id=%d" % coupon_id)))

    # ---------- 3. 同一用户并发限领 ----------
    print("\n== 3. 同用户并发限领 ==")
    coupon2 = http("POST", "/api/seller/coupons", {
        "name": "限领券-" + random_name(""), "thresholdAmount": 1.00, "discountAmount": 1.00,
        "totalQuantity": 10, "perUserLimit": 3, "startAt": now, "endAt": end}, seller_token).get("data") or {}
    coupon2_id = coupon2.get("id")

    def claim2_(_):
        return http("POST", "/api/coupons/%d/claim" % coupon2_id, {}, token).get("code")

    with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool:
        codes2 = list(pool.map(claim2_, range(6)))
    record("限领", "限领 3 张时并发领取成功 3 次", 3, codes2.count(0))
    record("限领", "该用户实得 3 张", 3,
           int(scalar("SELECT COUNT(*) FROM user_coupon WHERE coupon_id=%d AND user_id=%s"
                      % (coupon2_id, user_id))))

    # ---------- 清理 ----------
    print("\n== 清理 ==")
    order_ids = [row[0] for row in sql(
        "SELECT id FROM trade_order WHERE user_id=%s" % user_id)]
    if order_ids:
        ids = ",".join(order_ids)
        sql("DELETE FROM order_item WHERE order_id IN (%s)" % ids)
        sql("DELETE FROM trade_order WHERE id IN (%s)" % ids)
    sql("DELETE FROM user_coupon WHERE user_id=%s" % user_id)
    sql("DELETE FROM user_coupon WHERE coupon_id IN (%d,%d)" % (coupon_id, coupon2_id))
    sql("DELETE FROM coupon WHERE id IN (%d,%d)" % (coupon_id, coupon2_id))
    sql("DELETE FROM product_stock WHERE product_id=%d" % product_id)
    sql("DELETE FROM product WHERE id=%d" % product_id)
    claim_user_ids = ",".join(
        row[0] for row in sql("SELECT id FROM sys_user WHERE username IN ('%s')" % "','".join(names + [username])))
    if claim_user_ids:
        sql("DELETE FROM user_coupon WHERE user_id IN (%s)" % claim_user_ids)
        sql("DELETE FROM user_address WHERE user_id IN (%s)" % claim_user_ids)
        sql("DELETE FROM cart_item WHERE user_id IN (%s)" % claim_user_ids)
        sql("DELETE FROM user_behavior WHERE user_id IN (%s)" % claim_user_ids)
        sql("DELETE FROM sys_user WHERE id IN (%s)" % claim_user_ids)
    print("  测试商品/券/订单/用户已清理")

    total = len(CASES)
    failed = [case for case in CASES if not case[4]]
    print("\n%s\n并发巡检：%d/%d 通过，%d 失败" % ("-" * 60, total - len(failed), total, len(failed)))
    return 0 if not failed else 1


if __name__ == "__main__":
    sys.exit(run())

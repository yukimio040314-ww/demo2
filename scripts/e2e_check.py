#!/usr/bin/env python3
"""业务主链路端到端巡检（真实打后端，不 mock 业务服务）。

覆盖：认证鉴权、商品与自然语言搜索、购物车、优惠券、下单幂等、支付、
取消/超时回滚、发货、确认收货、售后、发票、越权访问与边界条件。

脚本自带数据快照与清理：结束后把商品库存/销量/版本、券领取量恢复原值，
删除测试用户及其业务数据（审计日志按设计保留，不可删除）。

用法：
    python scripts/e2e_check.py
    python scripts/e2e_check.py --keep          # 保留测试数据便于排查
    BASE_URL=http://127.0.0.1:8084 python scripts/e2e_check.py
"""

import argparse
import hashlib
import hmac
import json
import os
import random
import string
import subprocess
import sys
import threading
import urllib.parse
import time
import urllib.error
import urllib.request

BASE = os.environ.get("BASE_URL", "http://127.0.0.1:8084").rstrip("/")
CALLBACK_SECRET = os.environ.get("PAYMENT_CALLBACK_SECRET", "e2e-callback-secret")
DB = os.environ.get("MALL_DB", "mall")
MYSQL = os.environ.get("MYSQL_CLI", "mysql")
MYSQL_USER = os.environ.get("MYSQL_USERNAME", "root")
MYSQL_PASSWORD = os.environ.get("MYSQL_PASSWORD", "root")

CASES = []
SNAPSHOT = {"products": {}, "coupons": {}}


# --------------------------------------------------------------------------- 基础设施

def http(method, path, body=None, token=None, extra_headers=None):
    url = BASE + path
    data = json.dumps(body).encode("utf-8") if body is not None else None
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    if extra_headers:
        headers.update(extra_headers)
    request = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=20) as response:
            payload = response.read().decode("utf-8")
    except urllib.error.HTTPError as error:
        payload = error.read().decode("utf-8", "replace")
    except Exception as error:  # noqa: BLE001
        return {"code": -1, "message": "request failed: %s" % error}
    try:
        return json.loads(payload) if payload else {}
    except json.JSONDecodeError:
        return {"code": -2, "message": payload[:200]}


def record(group, name, expected, actual, detail=""):
    ok = actual == expected
    CASES.append((group, name, expected, actual, ok, detail))
    print("  [%s] %-44s expect=%-8s actual=%-8s %s"
          % ("PASS" if ok else "FAIL", name, expected, actual, "" if ok else detail))
    return ok


def api(group, name, expected_code, response):
    return record(group, name, expected_code, response.get("code"), response.get("message", ""))


def expect(group, name, expected, actual, detail=""):
    return record(group, name, expected, actual, detail)


def sql(statement):
    command = [MYSQL, "-u" + MYSQL_USER, "-p" + MYSQL_PASSWORD, "--default-character-set=utf8mb4",
               "-N", "-B", "-e", statement, DB]
    result = subprocess.run(command, capture_output=True, text=True, encoding="utf-8")
    if result.returncode != 0:
        raise SystemExit("SQL 执行失败: %s\n%s" % (statement, result.stderr))
    return [line.split("\t") for line in result.stdout.strip().splitlines() if line]


def scalar(statement):
    rows = sql(statement)
    return rows[0][0] if rows else None


def username(prefix):
    suffix = "".join(random.choice(string.ascii_lowercase + string.digits) for _ in range(6))
    return "%s_%s" % (prefix, suffix)


def login(user, password):
    body = http("POST", "/api/auth/login", {"username": user, "password": password})
    data = body.get("data") or {}
    return data.get("token") if body.get("code") == 0 else None


def register(user, nickname="E2E 测试用户"):
    return http("POST", "/api/auth/register",
                {"username": user, "password": "e2epass123", "nickname": nickname})


def money(value):
    return round(float(value), 2)


# --------------------------------------------------------------------------- 巡检

def run():
    print("目标后端: %s\n" % BASE)
    if http("GET", "/api/health").get("code") != 0:
        raise SystemExit("后端未就绪，请先启动服务")
    purge_stale()

    buyer_name, other_name = username("e2ebuyer"), username("e2eother")
    for name in (buyer_name, other_name):
        body = register(name)
        if body.get("code") != 0:
            raise SystemExit("注册测试用户失败: %s" % body)
    buyer_token, other_token = login(buyer_name, "e2epass123"), login(other_name, "e2epass123")
    seller_token, admin_token = login("seller", "123456"), login("admin", "123456")
    if not all([buyer_token, other_token, seller_token, admin_token]):
        raise SystemExit("账号登录失败（seller/admin 演示口令应为 123456）")

    buyer_id = scalar("SELECT id FROM sys_user WHERE username='%s'" % buyer_name)

    address = {"receiver": "巡检买家", "phone": "13800001111", "province": "上海市", "city": "上海市",
               "district": "浦东新区", "detail": "E2E 测试地址", "defaultAddress": True}
    body = http("POST", "/api/users/addresses", address, buyer_token)
    api("地址", "新用户创建收货地址", 0, body)
    buyer_address = (body.get("data") or {}).get("id")
    other_address = (http("POST", "/api/users/addresses", address, other_token).get("data") or {}).get("id")
    api("地址", "修改他人地址应 403", 403,
        http("POST", "/api/users/addresses?id=%s" % other_address, address, buyer_token))
    api("地址", "不支持的方法返回 405", 405,
        http("PUT", "/api/users/addresses?id=%s" % other_address, address, buyer_token))

    product = http("GET", "/api/products?page=1&size=1")["data"]["records"][0]
    product_id, price, stock = product["id"], money(product["price"]), product["stock"]
    coupons = http("GET", "/api/coupons", token=buyer_token).get("data") or []
    claimable = [c for c in coupons if c.get("claimable")]
    if not claimable:
        raise SystemExit("演示库缺少可领优惠券，请先执行 sql/seed-coupons.sql")
    coupon = claimable[0]

    SNAPSHOT["products"][product_id] = scalar(
        "SELECT CONCAT_WS(',', stock, sales, version) FROM product WHERE id=%d" % product_id)
    SNAPSHOT["coupons"][coupon["id"]] = scalar(
        "SELECT CONCAT_WS(',', claimed_quantity, total_quantity) FROM coupon WHERE id=%d" % coupon["id"])

    # ---------- 1. 认证与鉴权 ----------
    print("\n== 1. 认证与鉴权 ==")
    api("鉴权", "未登录访问发票列表应 401", 401, http("GET", "/api/invoices/mine"))
    api("鉴权", "未登录申请发票应 401", 401,
        http("POST", "/api/invoices", {"orderNo": "x", "type": 1, "title": "个人"}))
    api("鉴权", "未登录访问购物车应 401", 401, http("GET", "/api/cart"))
    api("鉴权", "未登录访问我的券应 401", 401, http("GET", "/api/coupons/mine"))
    api("鉴权", "买家访问商家看板应 403", 403, http("GET", "/api/seller/dashboard", token=buyer_token))
    api("鉴权", "买家访问管理后台应 403", 403, http("GET", "/api/admin/dashboard", token=buyer_token))
    api("鉴权", "卖家给不属于自己的订单发货被拒绝", 400,
        http("POST", "/api/seller/orders/999999/ship", None, seller_token))
    api("鉴权", "管理员访问商家接口应 403", 403, http("GET", "/api/seller/dashboard", token=admin_token))
    api("鉴权", "登出成功", 0, http("POST", "/api/auth/logout", {}, buyer_token))
    api("鉴权", "登出后 token 立即失效", 401, http("GET", "/api/orders", token=buyer_token))
    buyer_token = login(buyer_name, "e2epass123")
    expect("鉴权", "登出后立即重新登录可用", True, buyer_token is not None)
    api("鉴权", "缺少必填参数返回 400", 400, http("PUT", "/api/cart/1/selected", None, buyer_token))
    api("鉴权", "路径参数类型错误返回 400", 400, http("GET", "/api/orders/abc", token=buyer_token))

    # ---------- 2. 商品与搜索 ----------
    print("\n== 2. 商品与搜索 ==")
    body = http("GET", "/api/products?page=1&size=5")
    api("商品", "商品分页", 0, body)
    names = "".join(item["name"] for item in body["data"]["records"])
    expect("商品", "商品名中文未乱码", True, any("\u4e00" <= ch <= "\u9fff" for ch in names))
    body = http("GET", "/api/products?page=1&size=20&minPrice=100&maxPrice=500&sort=price_asc")
    prices = [money(item["price"]) for item in body["data"]["records"]]
    expect("商品", "价格区间与升序同时生效", True,
           bool(prices) and prices == sorted(prices) and all(100 <= p <= 500 for p in prices), str(prices))
    body = http("GET", "/api/products?page=1&size=1000")
    expect("商品", "size 超上限被压到 100 以内", True, 0 < len(body["data"]["records"]) <= 100,
           str(len(body["data"]["records"])))
    api("商品", "不存在的商品返回 404", 404, http("GET", "/api/products/999999"))
    body = http("POST", "/api/products/nl-search", {"query": "500 元以内的降噪耳机"})
    api("商品", "自然语言搜索", 0, body)
    chips = (body.get("data") or {}).get("chips") or []
    expect("商品", "自然语言搜索解析出条件", True, len(chips) > 0, str(chips))
    api("商品", "空查询被校验拦截", 400, http("POST", "/api/products/nl-search", {"query": ""}))

    # ---------- 2b. 结构化对比 ----------
    print("\n== 2b. 结构化对比 ==")
    body = http("GET", "/api/products/compare?ids=1,101,102")
    api("对比", "三件耳机对比", 0, body)
    data = body.get("data") or {}
    keys = [row["key"] for row in data.get("specs") or []]
    expect("对比", "参数按名称横向对齐", True,
           len(keys) >= 5 and len(set(keys)) == len(keys), str(keys))
    rows = {row["key"]: row for row in data.get("specs") or []}
    expect("对比", "续航按最高判定最优", [1], rows["续航"]["bestProductIds"], str(rows["续航"]["bestProductIds"]))
    expect("对比", "重量标记不可比不判优", [], rows["重量"]["bestProductIds"], str(rows["重量"]["bestProductIds"]))
    expect("对比", "蓝牙并列最优返回多件", [1, 102], rows["蓝牙版本"]["bestProductIds"], str(rows["蓝牙版本"]["bestProductIds"]))
    expect("对比", "每行覆盖全部商品", True, all(len(row["values"]) == 3 for row in data["specs"]))
    expect("对比", "最优值可在单元格中取到", "36", rows["续航"]["values"][0]["value"])

    body = http("GET", "/api/products/compare?ids=1,2")
    api("对比", "跨类目对比", 0, body)
    first_row = ((body.get("data") or {}).get("specs") or [{}])[0]
    expect("对比", "未维护参数标记缺失", True, any(cell["missing"] for cell in first_row.get("values", [])))
    expect("对比", "缺失单元格不返回空串", True,
           all(cell["value"] is None for cell in first_row.get("values", []) if cell["missing"]))

    body = http("GET", "/api/products/1/specs")
    api("对比", "单商品参数", 0, body)
    expect("对比", "单商品参数齐全", True, len(body.get("data") or []) >= 5)

    api("对比", "只选一件被拒绝", 400, http("GET", "/api/products/compare?ids=1"))
    api("对比", "超过四件被拒绝", 400, http("GET", "/api/products/compare?ids=1,101,102,2,4"))
    api("对比", "包含不存在商品被拒绝", 404, http("GET", "/api/products/compare?ids=999999,1"))
    api("对比", "缺少参数被拒绝", 400, http("GET", "/api/products/compare"))

    # ---------- 3. 购物车 ----------
    print("\n== 3. 购物车 ==")
    body = http("POST", "/api/cart", {"productId": product_id, "quantity": 2}, buyer_token)
    api("购物车", "加入购物车", 0, body)
    cart_id = (body.get("data") or {}).get("id")
    body = http("POST", "/api/cart", {"productId": product_id, "quantity": 1}, buyer_token)
    expect("购物车", "重复加购累加数量", 3, (body.get("data") or {}).get("quantity"))
    api("购物车", "数量 0 被校验拦截", 400, http("PUT", "/api/cart/%d" % cart_id, {"quantity": 0}, buyer_token))
    api("购物车", "数量超库存被拒绝", 400,
        http("PUT", "/api/cart/%d" % cart_id, {"quantity": stock + 100}, buyer_token))
    api("购物车", "修改数量为 2", 0, http("PUT", "/api/cart/%d" % cart_id, {"quantity": 2}, buyer_token))
    api("购物车", "操作他人购物车应 403", 403,
        http("PUT", "/api/cart/%d/selected?value=true" % cart_id, None, other_token))
    body = http("GET", "/api/cart", token=buyer_token)
    items = body.get("data") or []
    expect("购物车", "小计由服务端按现价计算", True,
           bool(items) and abs(money(items[0]["subtotal"]) - price * 2) < 0.01, str(items[:1]))

    # ---------- 4. 优惠券 ----------
    print("\n== 4. 优惠券 ==")
    api("优惠券", "领取优惠券", 0, http("POST", "/api/coupons/%d/claim" % coupon["id"], {}, buyer_token))
    mine = http("GET", "/api/coupons/mine?status=AVAILABLE", token=buyer_token).get("data") or []
    expect("优惠券", "我的券包含刚领取的券", True, len(mine) > 0)
    user_coupon_id = mine[0]["id"] if mine else None
    limit = coupon.get("perUserLimit", 1)
    last = None
    for _ in range(limit + 1):
        last = http("POST", "/api/coupons/%d/claim" % coupon["id"], {}, buyer_token)
    api("优惠券", "超过每人限领被拒绝", 400, last)
    expect("优惠券", "他人券列表互不可见", True,
           len(http("GET", "/api/coupons/mine", token=other_token).get("data") or []) == 0)
    http("POST", "/api/cart", {"productId": product_id, "quantity": 2}, other_token)
    body = http("GET", "/api/orders/preview/from-cart?userCouponId=%d" % user_coupon_id, token=other_token)
    other_preview = body.get("data") or {}
    expect("优惠券", "试算不接受他人券", 0.0, money(other_preview.get("discountAmount", 0)))
    expect("优惠券", "他人试算不返回我的券", True,
           all(option.get("userCouponId") != user_coupon_id for option in (other_preview.get("coupons") or [])))

    # 删除券：无人领取 → 物理删除；已有人领取 → 软删除隐藏（已领权益保留）
    def create_temp_coupon(tag):
        return (http("POST", "/api/seller/coupons", {
            "name": "E2E-%s-%d" % (tag, int(time.time() * 1000)),
            "thresholdAmount": 50.00, "discountAmount": 5.00, "totalQuantity": 10, "perUserLimit": 1,
            "startAt": time.strftime("%Y-%m-%dT%H:%M:%S", time.localtime(time.time() - 86400)),
            "endAt": time.strftime("%Y-%m-%dT%H:%M:%S", time.localtime(time.time() + 7 * 86400))
        }, seller_token).get("data") or {})

    fresh = create_temp_coupon("del")
    body = http("DELETE", "/api/seller/coupons/%d" % fresh["id"], None, seller_token)
    api("券删除", "删除未被领取的券", 0, body)
    expect("券删除", "无人领取走物理删除", "DELETED", (body.get("data") or {}).get("mode"))
    expect("券删除", "物理删除后模板行不存在", "0",
           scalar("SELECT COUNT(*) FROM coupon WHERE id=%d" % fresh["id"]))
    on_sale = http("GET", "/api/coupons", token=buyer_token).get("data") or []
    expect("券删除", "删除后领券中心不再出现", True, all(item["id"] != fresh["id"] for item in on_sale))
    api("券删除", "买家无权删除券", 403,
        http("DELETE", "/api/seller/coupons/%d" % fresh["id"], None, buyer_token))

    hidden = create_temp_coupon("hide")
    api("券删除", "领取一张待删除的券", 0, http("POST", "/api/coupons/%d/claim" % hidden["id"], {}, buyer_token))
    body = http("DELETE", "/api/seller/coupons/%d" % hidden["id"], None, seller_token)
    api("券删除", "删除已被领取的券", 0, body)
    expect("券删除", "已领取走软删除", "HIDDEN", (body.get("data") or {}).get("mode"))
    expect("券删除", "软删除后模板仍保留", "1",
           scalar("SELECT COUNT(*) FROM coupon WHERE id=%d AND deleted_at IS NOT NULL" % hidden["id"]))
    mine_after = http("GET", "/api/coupons/mine?status=AVAILABLE", token=buyer_token).get("data") or []
    expect("券删除", "已领券仍在我的券里", True, any(item["couponId"] == hidden["id"] for item in mine_after))
    api("券删除", "软删除后不能再被领取", 404,
        http("POST", "/api/coupons/%d/claim" % hidden["id"], {}, other_token))
    api("券删除", "重复删除被拒绝", 404,
        http("DELETE", "/api/seller/coupons/%d" % hidden["id"], None, seller_token))
    seller_list = http("GET", "/api/seller/coupons", token=seller_token).get("data") or []
    expect("券删除", "商家列表不再展示已删券", True,
           all(item["id"] not in (fresh["id"], hidden["id"]) for item in seller_list))

    # ---------- 5. 下单与试算 ----------
    print("\n== 5. 下单与试算 ==")
    body = http("GET", "/api/orders/preview/from-cart?userCouponId=%d" % user_coupon_id, token=buyer_token)
    api("下单", "结算试算", 0, body)
    preview = body.get("data") or {}
    payable = money(preview.get("payableAmount", 0))
    expect("下单", "试算优惠金额大于 0", True, float(preview.get("discountAmount", 0)) > 0,
           str(preview.get("discountAmount")))
    expect("下单", "应付 = 原价 - 优惠", True,
           abs(money(preview.get("originalAmount", 0)) - float(preview.get("discountAmount", 0)) - payable) < 0.01,
           str(preview))
    expect("下单", "试算返回可用券选项", True, len(preview.get("coupons") or []) > 0)

    body = http("POST", "/api/orders/from-cart",
                {"requestNo": "e2e-%d" % int(time.time() * 1000), "addressId": buyer_address,
                 "remark": "E2E", "userCouponId": user_coupon_id}, buyer_token)
    api("下单", "购物车下单（用券）", 0, body)
    order = body.get("data") or {}
    order_no, order_id = order.get("orderNo"), order.get("id")
    expect("下单", "订单应付与试算一致", True, abs(money(order.get("totalAmount", -1)) - payable) < 0.01,
           "%s vs %s" % (order.get("totalAmount"), payable))
    expect("下单", "订单记录券名", True, bool(order.get("couponName")))
    expect("下单", "下单扣减库存", stock - 2, int(scalar("SELECT stock FROM product WHERE id=%d" % product_id)))
    # 库存表才是权威数据，商品表只是投影；只查商品表会漏掉"扣减没落到库存表"的回归
    expect("下单", "下单同步扣减库存表", stock - 2,
           int(scalar("SELECT stock FROM product_stock WHERE product_id=%d" % product_id)))
    expect("下单", "下单后券置为 LOCKED", "LOCKED",
           scalar("SELECT status FROM user_coupon WHERE id=%d" % user_coupon_id))
    api("下单", "购物车已清空后再下单被拒绝", 400,
        http("POST", "/api/orders/from-cart",
             {"requestNo": "e2e-empty-%d" % int(time.time() * 1000), "addressId": buyer_address}, buyer_token))

    req_no = "e2e-idem-%d" % int(time.time() * 1000)
    first = http("POST", "/api/orders", {"requestNo": req_no, "addressId": buyer_address,
                                         "productId": product_id, "quantity": 1}, buyer_token)
    second = http("POST", "/api/orders", {"requestNo": req_no, "addressId": buyer_address,
                                          "productId": product_id, "quantity": 1}, buyer_token)
    api("下单", "单商品下单", 0, first)
    expect("下单", "重复 requestNo 幂等返回同一单", True,
           (first.get("data") or {}).get("id") == (second.get("data") or {}).get("id"))
    idem_order = first.get("data") or {}
    api("下单", "他人订单详情应 403", 403, http("GET", "/api/orders/%d" % idem_order["id"], token=other_token))
    api("下单", "使用他人地址下单被拒绝", 403,
        http("POST", "/api/orders", {"requestNo": "e2e-x-%d" % int(time.time() * 1000),
                                     "addressId": other_address, "productId": product_id, "quantity": 1},
             buyer_token))
    api("下单", "使用他人优惠券下单被拒绝", 403,
        http("POST", "/api/orders", {"requestNo": "e2e-c-%d" % int(time.time() * 1000),
                                     "addressId": other_address, "productId": product_id, "quantity": 1,
                                     "userCouponId": user_coupon_id}, other_token))
    api("下单", "库存不足下单被拒绝", 400,
        http("POST", "/api/orders", {"requestNo": "e2e-s-%d" % int(time.time() * 1000),
                                     "addressId": buyer_address, "productId": product_id,
                                     "quantity": stock + 1000}, buyer_token))

    # ---------- 6. 支付 ----------
    print("\n== 6. 支付 ==")
    api("支付", "支付他人订单应 403", 403, http("POST", "/api/payments/%s/mock" % order_no, {}, other_token))
    api("支付", "模拟支付成功", 0, http("POST", "/api/payments/%s/mock" % order_no, {}, buyer_token))
    expect("支付", "订单状态变为 PAID", "PAID",
           scalar("SELECT status FROM trade_order WHERE id=%d" % order_id))
    expect("支付", "券核销为 USED", "USED",
           scalar("SELECT status FROM user_coupon WHERE id=%d" % user_coupon_id))
    expect("支付", "支付后累计销量", True, int(scalar("SELECT sales FROM product WHERE id=%d" % product_id)) > 0)
    api("支付", "重复支付幂等", 0, http("POST", "/api/payments/%s/mock" % order_no, {}, buyer_token))
    api("支付", "已支付订单不可取消", 400, http("POST", "/api/orders/%d/cancel" % order_id, {}, buyer_token))
    # 支付回调：签名、时间戳窗口、nonce 防重放、金额校验
    cb_order = (http("POST", "/api/orders", {"requestNo": "e2e-cb-%d" % int(time.time() * 1000),
                                             "addressId": buyer_address, "productId": product_id,
                                             "quantity": 1}, buyer_token).get("data") or {})
    cb_no, cb_id, cb_amount = cb_order.get("orderNo"), cb_order.get("id"), money(cb_order.get("totalAmount"))
    payment_no = "PAY-%s" % cb_no
    stamp = int(time.time())

    def sign(order_no_, payment_no_, amount_, status_, ts_, nonce_):
        payload = "|".join(["v1", order_no_, payment_no_, "%.2f" % amount_, status_.upper(),
                            str(ts_), nonce_])
        return hmac.new(CALLBACK_SECRET.encode(), payload.encode("utf-8"), hashlib.sha256).hexdigest()

    def callback(body, timestamp=None, nonce=None, amount=None, payment=None, signature=None):
        payload = {"orderNo": body, "paymentNo": payment or payment_no,
                   "amount": cb_amount if amount is None else amount, "status": "SUCCESS",
                   "timestamp": stamp if timestamp is None else timestamp,
                   "nonce": nonce or ("nonce-%d" % random.randint(1000, 999999))}
        signature = signature if signature is not None else sign(
            payload["orderNo"], payload["paymentNo"], payload["amount"], "SUCCESS",
            payload["timestamp"], payload["nonce"])
        return http("POST", "/api/payments/callback", payload,
                    extra_headers={"X-Payment-Signature": signature})

    api("支付", "无签名回调被拒绝", 401, callback(cb_no, signature=""))
    api("支付", "错误签名被拒绝", 401, callback(cb_no, signature="deadbeef"))
    api("支付", "过期时间戳被拒绝", 401, callback(cb_no, timestamp=stamp - 3600))
    api("支付", "金额不匹配被拒绝", 400, callback(cb_no, amount=round(cb_amount + 1, 2)))
    expect("支付", "非法回调后订单仍未支付", "PENDING_PAYMENT",
           scalar("SELECT status FROM trade_order WHERE id=%d" % cb_id))
    replay_nonce = "replay-%d" % stamp
    api("支付", "合法签名回调成功", 0, callback(cb_no, nonce=replay_nonce))
    expect("支付", "回调后订单置为 PAID", "PAID",
           scalar("SELECT status FROM trade_order WHERE id=%d" % cb_id))
    expect("支付", "回调写入支付流水", "SUCCESS",
           scalar("SELECT status FROM payment_record WHERE order_no='%s'" % cb_no))
    api("支付", "nonce 重放被拒绝", 409, callback(cb_no, nonce=replay_nonce))
    api("支付", "同流水号重复回调幂等", 0, callback(cb_no, nonce="repeat-%d" % stamp))
    api("支付", "流水号被其他订单占用被拒绝", 400,
        callback(cb_no, payment="MOCK-%s" % order_no))

    # ---------- 7. 履约 ----------
    print("\n== 7. 履约 ==")
    api("履约", "商家订单列表", 0, http("GET", "/api/seller/orders", token=seller_token))
    api("履约", "买家无权发货", 403, http("POST", "/api/seller/orders/%d/ship" % order_id, {}, buyer_token))
    api("履约", "商家发货", 0, http("POST", "/api/seller/orders/%d/ship" % order_id, {}, seller_token))
    expect("履约", "订单状态变为 SHIPPED", "SHIPPED",
           scalar("SELECT status FROM trade_order WHERE id=%d" % order_id))
    api("履约", "重复发货被拒绝", 400, http("POST", "/api/seller/orders/%d/ship" % order_id, {}, seller_token))
    api("履约", "确认他人订单应 403", 403, http("POST", "/api/orders/%d/confirm" % order_id, {}, other_token))
    api("履约", "确认收货", 0, http("POST", "/api/orders/%d/confirm" % order_id, {}, buyer_token))
    expect("履约", "订单状态变为 COMPLETED", "COMPLETED",
           scalar("SELECT status FROM trade_order WHERE id=%d" % order_id))
    api("履约", "重复确认收货被拒绝", 400, http("POST", "/api/orders/%d/confirm" % order_id, {}, buyer_token))

    # ---------- 8b. 交易评价 ----------
    print("\n== 8b. 交易评价 ==")
    item_row = sql("SELECT id, product_id FROM order_item WHERE order_id = %d ORDER BY id LIMIT 1" % order_id)[0]
    item_id, item_product = int(item_row[0]), int(item_row[1])

    body = http("GET", "/api/products/%d/reviews" % item_product)
    api("评价", "商品评价公开可查", 0, body)
    expect("评价", "未评价时口碑总数为 0", 0, (body.get("data") or {})["summary"]["total"])

    api("评价", "未登录不能提交评价", 401,
        http("POST", "/api/reviews", {"orderItemId": item_id, "rating": 5, "content": "不错"}))
    api("评价", "不能评价他人订单", 403,
        http("POST", "/api/reviews", {"orderItemId": item_id, "rating": 5, "content": "不错"}, seller_token))
    api("评价", "评分超出 1~5 被校验拦截", 400,
        http("POST", "/api/reviews", {"orderItemId": item_id, "rating": 6, "content": "超范围"}, buyer_token))
    api("评价", "空评价内容被校验拦截", 400,
        http("POST", "/api/reviews", {"orderItemId": item_id, "rating": 5, "content": " "}, buyer_token))

    body = http("GET", "/api/reviews/mine", token=buyer_token)
    api("评价", "待评价列表可查", 0, body)
    expect("评价", "已完成订单出现在待评价", True,
           any(p["orderItemId"] == item_id for p in (body.get("data") or {}).get("pending") or []))

    # 库里可能已有演示评价，待回复计数按"基线 +1 / 回到基线"校验，避免被种子数据带偏
    pending_baseline = http("GET", "/api/seller/reviews/pending-reply", token=seller_token).get("data") or 0
    body = http("POST", "/api/reviews",
                {"orderItemId": item_id, "rating": 5, "content": "降噪效果确实好，通勤很安静", "anonymous": True}, buyer_token)
    api("评价", "提交匿名评价", 0, body)
    review_id = (body.get("data") or {}).get("id")
    expect("评价", "匿名评价不泄露昵称", "匿名用户", (body.get("data") or {}).get("nickname"))
    api("评价", "重复提交同一明细被拒绝", 400,
        http("POST", "/api/reviews", {"orderItemId": item_id, "rating": 4, "content": "再评一次"}, buyer_token))

    body = http("GET", "/api/reviews/mine", token=buyer_token)
    expect("评价", "已评价后从待评价移除", True,
           all(p["orderItemId"] != item_id for p in (body.get("data") or {}).get("pending") or []))
    expect("评价", "我的评价包含刚提交的一条", True,
           any(r["id"] == review_id for r in (body.get("data") or {}).get("posted") or []))
    expect("评价", "我的评价带 orderId 供订单卡片标记已评价", True,
           any(r["id"] == review_id and r.get("orderId") for r in (body.get("data") or {}).get("posted") or []))

    body = http("GET", "/api/products/%d/reviews" % item_product)
    summary = (body.get("data") or {}).get("summary") or {}
    expect("评价", "口碑总数变为 1", 1, summary.get("total"))
    expect("评价", "平均分为 5.0", 5.0, round(float(summary.get("average") or 0), 1))
    expect("评价", "5 星分布计数为 1", 1, (summary.get("distribution") or [{}])[0].get("total"))
    expect("评价", "评价列表可读", True, len((body.get("data") or {}).get("records", {}).get("records") or []) == 1)

    api("评价", "追评成功", 0,
        http("POST", "/api/reviews/%d/append" % review_id, {"content": "用了一周补一句"}, buyer_token))
    api("评价", "重复追评被拒绝", 400,
        http("POST", "/api/reviews/%d/append" % review_id, {"content": "再追一次"}, buyer_token))
    api("评价", "不能追评他人评价", 403,
        http("POST", "/api/reviews/%d/append" % review_id, {"content": "越权追评"}, seller_token))

    expect("评价", "回复前待回复计数为基线 +1", pending_baseline + 1,
           http("GET", "/api/seller/reviews/pending-reply", token=seller_token).get("data"))
    api("评价", "商家回复本店评价", 0,
        http("POST", "/api/reviews/%d/reply" % review_id, {"content": "感谢反馈，已记录"}, seller_token))
    expect("评价", "回复后待回复计数回到基线", pending_baseline,
           http("GET", "/api/seller/reviews/pending-reply", token=seller_token).get("data"))
    api("评价", "买家不能查看卖家待回复计数", 403,
        http("GET", "/api/seller/reviews/pending-reply", token=buyer_token))
    api("评价", "重复回复被拒绝", 400,
        http("POST", "/api/reviews/%d/reply" % review_id, {"content": "再回一次"}, seller_token))
    api("评价", "买家不能回复评价", 403,
        http("POST", "/api/reviews/%d/reply" % review_id, {"content": "越权回复"}, buyer_token))

    body = http("GET", "/api/seller/reviews", token=seller_token)
    api("评价", "商家评价列表", 0, body)
    expect("评价", "商家列表包含该评价且带回复", True,
           any(r["id"] == review_id and r.get("replyContent") for r in (body.get("data") or {}).get("records") or []))

    api("评价", "隐藏评价缺少原因被拒绝", 400,
        http("PUT", "/api/admin/reviews/%d/status" % review_id, {"value": 0}, admin_token))
    api("评价", "管理员隐藏评价", 0,
        http("PUT", "/api/admin/reviews/%d/status" % review_id, {"value": 0, "reason": "含外部联系方式"}, admin_token))
    body = http("GET", "/api/products/%d/reviews" % item_product)
    expect("评价", "隐藏后口碑总数为 0", 0, ((body.get("data") or {}).get("summary") or {}).get("total"))
    expect("评价", "隐藏后评价不再展示", 0,
           len((body.get("data") or {}).get("records", {}).get("records") or []))
    api("评价", "恢复评价", 0,
        http("PUT", "/api/admin/reviews/%d/status" % review_id, {"value": 1}, admin_token))
    body = http("GET", "/api/products/%d/reviews" % item_product)
    expect("评价", "恢复后口碑总数回到 1", 1, ((body.get("data") or {}).get("summary") or {}).get("total"))
    expect("评价", "治理操作已写审计", "2",
           scalar("SELECT COUNT(*) FROM audit_log WHERE action IN ('REVIEW_HIDE','REVIEW_RESTORE') AND target_id=%d" % review_id))
    body = http("GET", "/api/admin/reviews", token=admin_token)
    api("评价", "管理端评价列表", 0, body)
    expect("评价", "管理端能看到全平台评价", True,
           any(r["id"] == review_id for r in (body.get("data") or {}).get("records") or []))
    api("评价", "商家不能访问管理端评价列表", 403, http("GET", "/api/admin/reviews", token=seller_token))

    # ---------- 8. 售后 ----------
    print("\n== 8. 售后 ==")
    api("售后", "未支付订单申请售后被拒绝", 400,
        http("POST", "/api/after-sales", {"orderId": idem_order["id"], "type": "REFUND", "reason": "不想要"},
             buyer_token))
    api("售后", "为他人订单申请售后应 403", 403,
        http("POST", "/api/after-sales", {"orderId": order_id, "type": "REFUND", "reason": "瑕疵"}, other_token))
    body = http("POST", "/api/after-sales", {"orderId": order_id, "type": "REFUND", "reason": "商品瑕疵"},
                buyer_token)
    api("售后", "申请退款", 0, body)
    after_sale_id = (body.get("data") or {}).get("id")
    api("售后", "重复申请被拒绝", 400,
        http("POST", "/api/after-sales", {"orderId": order_id, "type": "REFUND", "reason": "再次"}, buyer_token))
    api("售后", "买家无权审核售后", 403,
        http("POST", "/api/after-sales/%d/audit?approved=true" % after_sale_id, {}, buyer_token))
    api("售后", "商家审核通过退款", 0,
        http("POST", "/api/after-sales/%d/audit?approved=true&remark=ok" % after_sale_id, {}, seller_token))
    expect("售后", "售后单状态 APPROVED", "APPROVED",
           scalar("SELECT status FROM after_sale WHERE id=%d" % after_sale_id))
    api("售后", "重复审核被拒绝", 400,
        http("POST", "/api/after-sales/%d/audit?approved=false" % after_sale_id, {}, seller_token))

    # ---------- 9. 发票 ----------
    print("\n== 9. 发票 ==")
    body = http("POST", "/api/invoices", {"orderNo": order_no, "type": 1, "title": "巡检个人"}, buyer_token)
    api("发票", "个人发票申请", 0, body)
    invoice_id = (body.get("data") or {}).get("id")
    expect("发票", "发票金额取订单实付", True,
           abs(money(scalar("SELECT amount FROM invoice WHERE id=%d" % invoice_id)) - money(order["totalAmount"])) < 0.01)
    api("发票", "重复开票被拒绝", 400,
        http("POST", "/api/invoices", {"orderNo": order_no, "type": 1, "title": "重复"}, buyer_token))
    api("发票", "未完成订单不可开票", 400,
        http("POST", "/api/invoices", {"orderNo": idem_order["orderNo"], "type": 1, "title": "未完成"}, buyer_token))
    api("发票", "企业票税号校验", 400,
        http("POST", "/api/invoices", {"orderNo": order_no, "type": 2, "title": "公司", "taxNo": "123"}, buyer_token))
    api("发票", "买家无权开票", 403, http("POST", "/api/invoices/%d/issue" % invoice_id, {}, buyer_token))
    api("发票", "管理员开票", 0, http("POST", "/api/invoices/%d/issue" % invoice_id, {}, admin_token))
    invoice_no = scalar("SELECT invoice_no FROM invoice WHERE id=%d" % invoice_id)
    expect("发票", "发票号格式 INV+日期+6位", True,
           bool(invoice_no) and len(invoice_no) == 17 and invoice_no.startswith("INV"), str(invoice_no))
    api("发票", "重复开具被拒绝", 400, http("POST", "/api/invoices/%d/issue" % invoice_id, {}, admin_token))
    api("发票", "有退款记录后可红冲", 0,
        http("POST", "/api/invoices/%d/void" % invoice_id, {"reason": "测试红冲"}, admin_token))
    expect("发票", "红冲后状态 VOIDED", "VOIDED",
           scalar("SELECT status FROM invoice WHERE id=%d" % invoice_id))
    api("发票", "我的发票列表", 0, http("GET", "/api/invoices/mine", token=buyer_token))

    # ---------- 10. 取消与库存/券回滚 ----------
    print("\n== 10. 取消与回滚 ==")
    before_stock = int(scalar("SELECT stock FROM product WHERE id=%d" % product_id))
    second_coupon = next((c for c in claimable if c["id"] != coupon["id"]), None)
    second_user_coupon = None
    if second_coupon:
        SNAPSHOT["coupons"][second_coupon["id"]] = scalar(
            "SELECT CONCAT_WS(',', claimed_quantity, total_quantity) FROM coupon WHERE id=%d" % second_coupon["id"])
        http("POST", "/api/coupons/%d/claim" % second_coupon["id"], {}, buyer_token)
        owned = http("GET", "/api/coupons/mine?status=AVAILABLE", token=buyer_token).get("data") or []
        second_user_coupon = owned[0]["id"] if owned else None
    body = http("POST", "/api/orders", {"requestNo": "e2e-cancel-%d" % int(time.time() * 1000),
                                        "addressId": buyer_address, "productId": product_id, "quantity": 3,
                                        "userCouponId": second_user_coupon}, buyer_token)
    api("取消", "创建待支付订单", 0, body)
    cancel_id = (body.get("data") or {}).get("id")
    expect("取消", "下单后库存 -3", before_stock - 3,
           int(scalar("SELECT stock FROM product WHERE id=%d" % product_id)))
    if second_user_coupon:
        expect("取消", "待支付订单锁定券", "LOCKED",
               scalar("SELECT status FROM user_coupon WHERE id=%d" % second_user_coupon))
    api("取消", "取消待支付订单", 0, http("POST", "/api/orders/%d/cancel" % cancel_id, {}, buyer_token))
    expect("取消", "取消后库存回滚", before_stock,
           int(scalar("SELECT stock FROM product WHERE id=%d" % product_id)))
    if second_user_coupon:
        expect("取消", "取消后券退回 AVAILABLE", "AVAILABLE",
               scalar("SELECT status FROM user_coupon WHERE id=%d" % second_user_coupon))
    api("取消", "重复取消被拒绝", 400, http("POST", "/api/orders/%d/cancel" % cancel_id, {}, buyer_token))
    expect("取消", "取消不重复回滚库存", before_stock,
           int(scalar("SELECT stock FROM product WHERE id=%d" % product_id)))

    # ---------- 11. 超时关单 ----------
    print("\n== 11. 超时关单 ==")
    body = http("POST", "/api/orders", {"requestNo": "e2e-timeout-%d" % int(time.time() * 1000),
                                        "addressId": buyer_address, "productId": product_id, "quantity": 1},
                buyer_token)
    api("超时", "创建待支付订单", 0, body)
    timeout_id = (body.get("data") or {}).get("id")
    sql("UPDATE trade_order SET created_at = DATE_SUB(NOW(), INTERVAL 2 HOUR) WHERE id = %d" % timeout_id)
    deadline = time.time() + 75
    status = None
    while time.time() < deadline:
        status = scalar("SELECT status FROM trade_order WHERE id=%d" % timeout_id)
        if status == "CANCELLED":
            break
        time.sleep(3)
    expect("超时", "超时未支付自动关单", "CANCELLED", status)
    expect("超时", "关单后库存回滚", before_stock,
           int(scalar("SELECT stock FROM product WHERE id=%d" % product_id)))

    # ---------- 12. 管理端 ----------
    print("\n== 12. 管理端 ==")
    api("管理端", "总览统计", 0, http("GET", "/api/admin/dashboard", token=admin_token))
    body = http("GET", "/api/admin/audit-logs/verify", token=admin_token)
    api("管理端", "审计链校验", 0, body)
    expect("管理端", "审计链完整", True, bool((body.get("data") or {}).get("valid")),
           str(body.get("data"))[:120])
    api("管理端", "商家看板", 0, http("GET", "/api/seller/dashboard", token=seller_token))
    api("管理端", "管理员不能停用自己", 400,
        http("PUT", "/api/admin/users/%s/status?value=0" % scalar(
            "SELECT id FROM sys_user WHERE username='admin'"), None, admin_token))

    # ---------- 13. AI 导购 ----------
    print("\n== 13. AI 导购 ==")
    api("AI", "未登录不可用 AI 导购", 401, http("POST", "/api/ai/chat", {"message": "推荐耳机"}))
    body = http("POST", "/api/ai/chat", {"message": "预算 500 元以内，通勤用的降噪耳机"}, buyer_token)
    api("AI", "AI 对话（未配置模型时本地兜底）", 0, body)
    reply = (body.get("data") or {}).get("reply") or ""
    expect("AI", "兜底回复包含商品或明确说明", True, len(reply) > 0, reply[:60])
    expect("AI", "未传会话号时服务端补齐", True, bool((body.get("data") or {}).get("conversationId")))
    expect("AI", "回复通过事实校验", True, (body.get("data") or {}).get("factTrusted") is True)
    expect("AI", "通过校验时无越界项", 0, len((body.get("data") or {}).get("factIssues") or []))
    body = http("GET", "/api/ai/recommendations", token=buyer_token)
    api("AI", "个性化推荐", 0, body)
    body = http("POST", "/api/ai/chat", {"message": "帮我对比一下这几款降噪耳机"}, buyer_token)
    api("AI", "对比意图走结构化对比", 0, body)
    reply = (body.get("data") or {}).get("reply") or ""
    # 规格差异文案用"更优"（2 款以上逐项对比时比"最优"更准确），两种标记都算通过
    expect("AI", "对比回复包含参数与更优标记", True,
           "续航" in reply and ("更优" in reply or "最优" in reply), reply[:70])
    body = http("POST", "/api/ai/chat", {"message": "预算 800 元以内，主要通勤，重视降噪和续航，帮我选两款"}, buyer_token)
    picked = (body.get("data") or {}).get("suggestedProductIds") or []
    expect("AI", "预算遵循：899 旗舰不入选", True, 1 not in picked, str(picked))
    expect("AI", "预算内恰好选出两款", 2, len(picked), str(picked))

    api("AI", "AI 空消息被校验拦截", 400, http("POST", "/api/ai/chat", {"message": ""}, buyer_token))

    # 会话并发：同一会话号并发提问，服务端按 List 原子追加，不丢消息也不报错
    conversation = "e2e-concurrent-%d" % int(time.time())
    results = []

    def ask(index):
        results.append(http("POST", "/api/ai/chat",
                            {"conversationId": conversation, "message": "并发问题%d" % index}, buyer_token))

    workers = [threading.Thread(target=ask, args=(index,)) for index in range(1, 4)]
    for worker in workers:
        worker.start()
    for worker in workers:
        worker.join()
    expect("AI", "并发同会话提问全部成功", 0, len([item for item in results if item.get("code") != 0]),
           str([item.get("code") for item in results]))
    expect("AI", "并发请求复用同一会话号", 1,
           len({(item.get("data") or {}).get("conversationId") for item in results}), str(results)[:80])
    api("AI", "他人会话号被拒绝", 403,
        http("POST", "/api/ai/chat", {"conversationId": conversation, "message": "换个账号继续"}, other_token))

    # 两段式写操作：Agent 只生成草稿，确认接口按 token 一次性执行
    api("AI", "未登录不可确认动作", 401, http("POST", "/api/ai/actions/not-a-token/confirm", {}))
    api("AI", "确认不存在的动作被拒绝", 404, http("POST", "/api/ai/actions/not-a-token/confirm", {}, buyer_token))
    api("AI", "取消不存在的动作保持幂等", 0, http("DELETE", "/api/ai/actions/not-a-token", None, buyer_token))

    # ---------- 14. 收藏与浏览足迹 ----------
    print("\n== 14. 收藏与浏览足迹 ==")
    fav_product = int(scalar("SELECT id FROM product WHERE status=1 AND stock>10 ORDER BY id LIMIT 1"))
    api("收藏", "未登录不能收藏", 401, http("POST", "/api/favorites", {"productId": fav_product}))
    api("收藏", "收藏商品", 0, http("POST", "/api/favorites", {"productId": fav_product}, buyer_token))
    body = http("POST", "/api/favorites", {"productId": fav_product}, buyer_token)
    api("收藏", "重复收藏幂等", 0, body)
    expect("收藏", "重复收藏仍只有一条", 1, body.get("data"), str(body.get("data")))
    api("收藏", "收藏不存在的商品被拒绝", 404, http("POST", "/api/favorites", {"productId": 999999}, buyer_token))
    body = http("GET", "/api/favorites", token=buyer_token)
    api("收藏", "我的收藏列表", 0, body)
    favorite_ids = [row.get("productId") for row in (body.get("data") or {}).get("records") or []]
    expect("收藏", "列表包含已收藏商品", True, fav_product in favorite_ids, str(favorite_ids))
    expect("收藏", "收藏项标记可购买", True,
           all(row.get("available") is True for row in (body.get("data") or {}).get("records") or []))
    expect("收藏", "他人看不到我的收藏", 0,
           (http("GET", "/api/favorites", token=other_token).get("data") or {}).get("total"))
    api("收藏", "取消收藏", 0, http("DELETE", "/api/favorites/%d" % fav_product, None, buyer_token))
    api("收藏", "重复取消保持幂等", 0, http("DELETE", "/api/favorites/%d" % fav_product, None, buyer_token))
    expect("收藏", "取消后收藏列表为空", 0,
           (http("GET", "/api/favorites", token=buyer_token).get("data") or {}).get("total"))

    http("GET", "/api/products/%d" % fav_product, token=buyer_token)
    http("GET", "/api/products/%d" % fav_product, token=buyer_token)
    body = http("GET", "/api/footprints", token=buyer_token)
    api("足迹", "浏览足迹列表", 0, body)
    records = (body.get("data") or {}).get("records") or []
    target = [row for row in records if row.get("productId") == fav_product]
    expect("足迹", "详情页浏览写入足迹", 1, len(target), str(records)[:80])
    expect("足迹", "重复浏览累加次数", True, bool(target) and int(target[0].get("viewCount") or 0) >= 2,
           str(target[:1]))
    expect("足迹", "他人看不到我的足迹", 0,
           (http("GET", "/api/footprints", token=other_token).get("data") or {}).get("total"))
    api("足迹", "关闭个性化推荐", 0,
        http("PUT", "/api/footprints/personalization?enabled=false", None, buyer_token))
    expect("足迹", "个性化开关已关闭", False,
           http("GET", "/api/footprints/personalization", token=buyer_token).get("data"))
    api("足迹", "关闭个性化后推荐仍可用", 0,
        http("POST", "/api/ai/chat", {"message": "根据我的偏好推荐"}, buyer_token))
    api("足迹", "重新开启个性化", 0,
        http("PUT", "/api/footprints/personalization?enabled=true", None, buyer_token))
    api("足迹", "删除单条足迹", 0, http("DELETE", "/api/footprints/%d" % fav_product, None, buyer_token))
    remaining = (http("GET", "/api/footprints", token=buyer_token).get("data") or {}).get("records") or []
    expect("足迹", "删除后不再包含该商品", True,
           all(row.get("productId") != fav_product for row in remaining), str(remaining)[:80])
    api("足迹", "清空足迹", 0, http("DELETE", "/api/footprints", None, buyer_token))
    expect("足迹", "清空后总量为 0", 0,
           (http("GET", "/api/footprints", token=buyer_token).get("data") or {}).get("total"))

    # ---------- 15. 知识库与规则问答 ----------
    print("\n== 15. 知识库与规则问答 ==")
    api("知识库", "未登录不能查知识库", 401, http("GET", "/api/knowledge/articles"))
    body = http("GET", "/api/knowledge/articles?page=1&size=20", token=buyer_token)
    api("知识库", "已发布条目可分页查询", 0, body)
    expect("知识库", "种子条目已导入", True,
           int((body.get("data") or {}).get("total") or 0) >= 20, str((body.get("data") or {}).get("total")))
    body = http("GET", "/api/knowledge/articles?keyword=" + urllib.parse.quote("退货"), token=buyer_token)
    expect("知识库", "按关键词可筛到退货条目", True,
           any("退货" in (row.get("title") or "") for row in (body.get("data") or {}).get("records") or []))

    # 无模型时走资料原文兜底：这一步同时验证“关掉 AI 仍能答规则”和 citations 产出
    body = http("POST", "/api/ai/chat", {"message": "退货退款需要什么条件"}, buyer_token)
    api("知识库", "规则问题可正常回答", 0, body)
    citations = (body.get("data") or {}).get("citations") or []
    expect("知识库", "规则问题带引用", True, len(citations) > 0, str(citations)[:80])
    expect("知识库", "引用含标题与摘要", True,
           all(item.get("title") and item.get("snippet") for item in citations))
    body = http("POST", "/api/ai/chat", {"message": "帮我推荐 500 以内的耳机"}, buyer_token)
    expect("知识库", "导购问题不返回引用", 0, len((body.get("data") or {}).get("citations") or []))

    created = http("POST", "/api/admin/knowledge/articles",
                   {"title": "E2E 临时规则（临时）", "category": "售后",
                    "content": "临时条目，用于验证下线后不再对检索生效。", "keywords": "临时 下线", "priority": 0},
                   admin_token)
    api("知识库", "管理员新增条目", 0, created)
    article_id = (created.get("data") or {}).get("id")
    api("知识库", "同名条目被拒绝", 400,
        http("POST", "/api/admin/knowledge/articles",
             {"title": "E2E 临时规则（临时）", "content": "重复标题"}, admin_token))
    api("知识库", "买家不能新增条目", 403,
        http("POST", "/api/admin/knowledge/articles",
             {"title": "越权条目（临时）", "content": "不该成功"}, buyer_token))
    api("知识库", "管理员下线条目", 0,
        http("PUT", "/api/admin/knowledge/articles/%d/status?value=0" % article_id, None, admin_token))
    api("知识库", "下线后详情不可见", 404,
        http("GET", "/api/knowledge/articles/%d" % article_id, token=buyer_token))
    api("知识库", "管理员恢复条目", 0,
        http("PUT", "/api/admin/knowledge/articles/%d/status?value=1" % article_id, None, admin_token))
    expect("知识库", "恢复后详情可见", 0,
           http("GET", "/api/knowledge/articles/%d" % article_id, token=buyer_token).get("code"))

    return buyer_name, other_name


# --------------------------------------------------------------------------- 清理

def purge_stale():
    rows = sql("SELECT id FROM sys_user WHERE username LIKE 'e2e%'")
    if not rows:
        return
    ids = ",".join(row[0] for row in rows)
    print("清理上一轮残留测试用户 %d 个" % len(rows))
    order_nos = [row[0] for row in sql("SELECT order_no FROM trade_order WHERE user_id IN (%s)" % ids)]
    if order_nos:
        sql("DELETE FROM payment_record WHERE order_no IN ('%s')" % "','".join(order_nos))
    sql("DELETE FROM product_review WHERE user_id IN (%s)" % ids)
    sql("DELETE FROM order_item WHERE order_id IN (SELECT id FROM trade_order WHERE user_id IN (%s))" % ids)
    sql("DELETE FROM trade_order WHERE user_id IN (%s)" % ids)
    for table in ("after_sale", "invoice", "cart_item", "user_coupon", "user_behavior", "user_address", "product_favorite", "product_footprint"):
        sql("DELETE FROM %s WHERE user_id IN (%s)" % (table, ids))
    sql("DELETE FROM sys_user WHERE id IN (%s)" % ids)
    sql("DELETE FROM user_coupon WHERE coupon_id IN (SELECT id FROM coupon WHERE name LIKE 'E2E-%')")
    sql("DELETE FROM coupon WHERE name LIKE 'E2E-%'")


def cleanup(buyer_name, other_name):
    print("\n== 清理测试数据 ==")
    ids = [row[0] for row in sql(
        "SELECT id FROM sys_user WHERE username IN ('%s','%s')" % (buyer_name, other_name))]
    if not ids:
        print("  无可清理用户")
        return
    id_list = ",".join(ids)
    order_nos = [row[0] for row in sql("SELECT order_no FROM trade_order WHERE user_id IN (%s)" % id_list)]
    if order_nos:
        sql("DELETE FROM payment_record WHERE order_no IN ('%s')" % "','".join(order_nos))
    sql("DELETE FROM product_review WHERE user_id IN (%s)" % id_list)
    sql("DELETE FROM order_item WHERE order_id IN (SELECT id FROM trade_order WHERE user_id IN (%s))" % id_list)
    sql("DELETE FROM trade_order WHERE user_id IN (%s)" % id_list)
    for table in ("after_sale", "invoice", "cart_item", "user_coupon", "user_behavior", "user_address", "product_favorite", "product_footprint"):
        sql("DELETE FROM %s WHERE user_id IN (%s)" % (table, id_list))
    sql("DELETE FROM sys_user WHERE id IN (%s)" % id_list)
    sql("DELETE FROM user_coupon WHERE coupon_id IN (SELECT id FROM coupon WHERE name LIKE 'E2E-%')")
    sql("DELETE FROM coupon WHERE name LIKE 'E2E-%'")
    sql("DELETE FROM knowledge_article WHERE title LIKE '%（临时）%'")
    for pid, snapshot in SNAPSHOT["products"].items():
        stock, sales, version = snapshot.split(",")
        sql("UPDATE product SET stock=%s, sales=%s, version=%s WHERE id=%s" % (stock, sales, version, pid))
        # 库存表是权威数据，快照恢复必须两边一起写，否则下一次巡检会带着漂移的库存开跑
        sql("UPDATE product_stock SET stock=%s, sales=%s WHERE product_id=%s" % (stock, sales, pid))
    for cid, snapshot in SNAPSHOT["coupons"].items():
        claimed, total = snapshot.split(",")
        sql("UPDATE coupon SET claimed_quantity=%s, total_quantity=%s WHERE id=%s" % (claimed, total, cid))
    print("  已删除 %d 个测试用户及其业务数据，库存/销量/券量已恢复" % len(ids))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--keep", action="store_true", help="保留测试数据用于排查")
    args = parser.parse_args()
    result = run()
    if not args.keep:
        cleanup(*result)
    total = len(CASES)
    failed = [case for case in CASES if not case[4]]
    print("\n%s\n巡检结果：%d/%d 通过，%d 失败" % ("-" * 60, total - len(failed), total, len(failed)))
    if failed:
        print("\n失败明细：")
        for group, name, expected, actual, _, detail in failed:
            print("  - [%s] %s 期望=%s 实际=%s %s" % (group, name, expected, actual, detail or ""))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

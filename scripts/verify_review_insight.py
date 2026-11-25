#!/usr/bin/env python
"""评价要点摘要联调：需要后端已启动，并传入买家/商家令牌。

用法：
    MALL_BUYER_TOKEN=... MALL_SELLER_TOKEN=... python scripts/verify_review_insight.py

链路：建品上架 → 两笔订单各走完 支付/发货/收货 → 分别写 5 星与 1 星评价
      → 调 /products/{id}/review-insight 校验好评、差评聚类与原文摘录。

脚本自己清理本地产出的商品与订单（账号由调用方管理）。
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

BASE = os.environ.get("MALL_BASE", "http://localhost:8084/api")
MYSQL = os.environ.get("MYSQL_CLI", "mysql")
MYSQL_USER = os.environ.get("MYSQL_USERNAME", "root")
MYSQL_PASSWORD = os.environ.get("MYSQL_PASSWORD", "root")
DB = os.environ.get("MALL_DB", "mall")

passed = 0
failed = 0
created = {"product": None, "orders": []}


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
    """业务码优先：本项目统一 HTTP 200 + Result.code。"""
    return body.get("code", 0 if http_status == 200 else http_status)


def check(name, ok, detail=""):
    global passed, failed
    if ok:
        passed += 1
        print("  PASS  " + name)
    else:
        failed += 1
        print("  FAIL  " + name + (("  -> " + str(detail)) if detail else ""))


def sql(statement):
    subprocess.run([MYSQL, "-u" + MYSQL_USER, "-p" + MYSQL_PASSWORD, "--default-character-set=utf8mb4",
                    "-e", statement], check=False, capture_output=True, text=True)


def buy_and_complete(buyer, seller, product_id, address_id, suffix, tag):
    """下单 → 支付 → 发货 → 收货，返回订单明细 id。"""
    status, body = call("POST", "/orders", buyer, {
        "requestNo": "RI" + suffix + tag, "addressId": address_id, "productId": product_id,
        "quantity": 1, "remark": "评价摘要联调"
    })
    order = body.get("data") or {}
    order_id = order.get("id")
    if not order_id:
        return None, body
    created["orders"].append(order_id)
    call("POST", "/payments/%s/mock" % order.get("orderNo"), buyer)
    call("POST", "/seller/orders/%d/ship" % order_id, seller)
    call("POST", "/orders/%d/confirm" % order_id, buyer)
    status, body = call("GET", "/orders/%d" % order_id, buyer)
    items = (body.get("data") or {}).get("items") or []
    return (items[0].get("id") if items else None), body


def main():
    buyer = os.environ.get("MALL_BUYER_TOKEN")
    seller = os.environ.get("MALL_SELLER_TOKEN")
    if not buyer or not seller:
        sys.exit("需要 MALL_BUYER_TOKEN / MALL_SELLER_TOKEN 两个令牌")
    suffix = str(int(time.time()))[-6:]

    print("[1] 商家建品上架")
    status, body = call("POST", "/products", seller, {
        "name": "评价摘要联调商品" + suffix, "categoryId": 1, "brand": "TEST",
        "description": "联调用", "mainImage": "", "price": 99.00, "stock": 5
    })
    product_id = (body.get("data") or {}).get("id")
    created["product"] = product_id
    check("商品创建成功", code(body, status) == 0 and product_id, body)
    if not product_id:
        return 1
    status, body = call("PUT", "/products/%d/status?value=1" % product_id, seller)
    check("商品上架成功", code(body, status) == 0, body)

    print("[2] 无评价时摘要可直接返回")
    status, body = call("GET", "/products/%d/review-insight" % product_id)
    insight = body.get("data") or {}
    check("无评价返回成功", code(body, status) == 0, body)
    check("analyzed 为 0", insight.get("analyzed") == 0, insight.get("analyzed"))
    check("提示暂无评价", "暂无可见评价" in (insight.get("summary") or ""), insight.get("summary"))

    print("[3] 买家创建地址并完成两笔订单")
    status, body = call("POST", "/users/addresses", buyer, {
        "receiver": "联调收件人", "phone": "13900000000", "province": "广东省",
        "city": "深圳市", "district": "南山区", "detail": "科技园 1 号", "defaultAddress": False
    })
    address_id = (body.get("data") or {}).get("id")
    check("收货地址创建成功", code(body, status) == 0 and address_id, body)

    good_item, good_body = buy_and_complete(buyer, seller, product_id, address_id, suffix, "A")
    check("第一笔订单完成并拿到明细", good_item is not None, good_body)
    bad_item, bad_body = buy_and_complete(buyer, seller, product_id, address_id, suffix, "B")
    check("第二笔订单完成并拿到明细", bad_item is not None, bad_body)
    if not good_item or not bad_item:
        return 1

    print("[4] 分别写 5 星与 1 星评价")
    status, body = call("POST", "/reviews", buyer, {
        "orderItemId": good_item, "rating": 5,
        "content": "音质很好，续航也够用，戴一天不夹耳", "anonymous": False
    })
    check("5 星评价提交成功", code(body, status) == 0, body)
    status, body = call("POST", "/reviews", buyer, {
        "orderItemId": bad_item, "rating": 1,
        "content": "快递太慢了，包装也被压扁，售后回复还慢", "anonymous": False
    })
    check("1 星评价提交成功", code(body, status) == 0, body)

    print("[5] 校验摘要")
    status, body = call("GET", "/products/%d/review-insight" % product_id)
    insight = body.get("data") or {}
    pros = [topic.get("label") for topic in (insight.get("pros") or [])]
    cons = [topic.get("label") for topic in (insight.get("cons") or [])]
    summary = insight.get("summary") or ""
    check("摘要接口返回成功", code(body, status) == 0, body)
    check("统计条数为 2", insight.get("analyzed") == 2, insight.get("analyzed"))
    check("好评聚出音质与续航", "音质" in pros and "续航" in pros, pros)
    check("差评聚出物流与包装", "物流" in cons and "包装" in cons, cons)
    check("好评不混入差评要点", "物流" not in pros, pros)
    check("摘句来自评价原文", any("音质" in (t.get("quote") or "") for t in insight.get("pros") or []), pros)
    check("摘要文案含统计口径", "最近 2 条可见评价" in summary and "好评 1 条、差评 1 条" in summary, summary)

    print("[6] 边界")
    status, body = call("GET", "/products/99999999/review-insight")
    check("不存在的商品返回 404", code(body, status) == 404, body)

    print("[7] 清理本次产出")
    order_ids = ",".join(str(i) for i in created["orders"]) or "0"
    sql("DELETE FROM {db}.product_review WHERE product_id = {pid};"
        "DELETE FROM {db}.order_item WHERE order_id IN ({oids});"
        "DELETE FROM {db}.payment_record WHERE order_no IN (SELECT order_no FROM {db}.trade_order WHERE id IN ({oids}));"
        "DELETE FROM {db}.order_notification WHERE order_no IN (SELECT order_no FROM {db}.trade_order WHERE id IN ({oids}));"
        "DELETE FROM {db}.points_ledger WHERE order_no IN (SELECT order_no FROM {db}.trade_order WHERE id IN ({oids}));"
        "DELETE FROM {db}.order_logistics WHERE order_id IN ({oids});"
        "DELETE FROM {db}.trade_order WHERE id IN ({oids});"
        "DELETE FROM {db}.user_address WHERE id = {aid};"
        "DELETE FROM {db}.product_stock WHERE product_id = {pid};"
        "DELETE FROM {db}.product WHERE id = {pid};"
        .format(db=DB, pid=product_id, oids=order_ids, aid=address_id))
    status, body = call("GET", "/products/%d/review-insight" % product_id)
    check("清理后商品已不可查", code(body, status) == 404, body)

    print("\n结果：%d 项通过，%d 项失败" % (passed, failed))
    return 0 if failed == 0 else 1


if __name__ == "__main__":
    sys.exit(main())

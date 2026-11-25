#!/usr/bin/env python
"""退款回写与物流可见联调：需要后端已启动，并传入买家/商家/管理员三个令牌。

用法：
    MALL_BUYER_TOKEN=... MALL_SELLER_TOKEN=... MALL_ADMIN_TOKEN=... \
        python scripts/verify_refund_logistics.py

链路：商家建品上架 → 买家下单支付 → 商家发货（拿单号）→ 买家查物流 → 确认收货
      → 买家申请售后 → 管理员审核 → 订单回写已退金额。
脚本不写死账号，也不会清理数据；跑完会在演示库留下一个商品与一笔已退款订单。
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


def tokens():
    buyer = os.environ.get("MALL_BUYER_TOKEN")
    seller = os.environ.get("MALL_SELLER_TOKEN")
    admin = os.environ.get("MALL_ADMIN_TOKEN")
    if not all((buyer, seller, admin)):
        sys.exit("需要 MALL_BUYER_TOKEN / MALL_SELLER_TOKEN / MALL_ADMIN_TOKEN 三个令牌")
    return buyer, seller, admin


def main():
    buyer, seller, admin = tokens()
    suffix = str(int(time.time()))[-6:]

    print("[1] 商家建品并上架")
    status, body = call("POST", "/products", seller, {
        "name": "退款物流联调商品" + suffix, "categoryId": 1, "brand": "TEST",
        "description": "联调用", "mainImage": "", "price": 128.00, "stock": 3
    })
    product_id = (body.get("data") or {}).get("id")
    check("商品创建成功", code(body, status) == 0 and product_id, body)
    if not product_id:
        print("\n结果：%d 项通过，%d 项失败" % (passed, failed))
        return 1
    status, body = call("PUT", "/products/%d/status?value=1" % product_id, seller)
    check("商品上架成功", code(body, status) == 0, body)

    print("[2] 买家下单并支付")
    status, body = call("POST", "/users/addresses", buyer, {
        "receiver": "联调收件人", "phone": "13900000000", "province": "广东省",
        "city": "深圳市", "district": "南山区", "detail": "科技园 1 号", "defaultAddress": True
    })
    address_id = (body.get("data") or {}).get("id")
    check("收货地址创建成功", code(body, status) == 0 and address_id, body)

    request_no = "RL" + suffix
    status, body = call("POST", "/orders", buyer, {
        "requestNo": request_no, "addressId": address_id, "productId": product_id,
        "quantity": 1, "remark": "退款物流联调"
    })
    order = body.get("data") or {}
    order_id, order_no, total = order.get("id"), order.get("orderNo"), order.get("totalAmount")
    check("下单成功", code(body, status) == 0 and order_id, body)
    if not order_id:
        print("\n结果：%d 项通过，%d 项失败" % (passed, failed))
        return 1
    check("新订单初始无退款", order.get("refundStatus") == "NONE", order.get("refundStatus"))

    status, body = call("POST", "/payments/%s/mock" % order_no, buyer)
    check("演示支付成功", code(body, status) == 0, body)

    print("[3] 商家发货")
    query = urllib.parse.urlencode({"carrier": "京东物流", "trackingNo": "JD" + suffix})
    status, body = call("POST", "/seller/orders/%d/ship?%s" % (order_id, query), seller)
    shipped = body.get("data") or {}
    check("发货接口返回 200", code(body, status) == 0, body)
    check("发货返回承运商", shipped.get("carrier") == "京东物流", shipped)
    check("发货返回运单号", shipped.get("trackingNo") == "JD" + suffix, shipped)

    print("[4] 买家查看物流")
    status, body = call("GET", "/orders/%d/logistics" % order_id, buyer)
    logistics = body.get("data") or {}
    check("物流可查", code(body, status) == 0, body)
    check("物流状态为已发货", logistics.get("status") == "SHIPPED", logistics)
    check("物流带运单号", logistics.get("trackingNo") == "JD" + suffix, logistics)

    print("[5] 确认收货")
    status, body = call("POST", "/orders/%d/confirm" % order_id, buyer)
    check("确认收货成功", code(body, status) == 0, body)
    status, body = call("GET", "/orders/%d/logistics" % order_id, buyer)
    check("物流转为已签收", (body.get("data") or {}).get("status") == "DELIVERED", body.get("data"))

    print("[6] 售后审核回写订单")
    status, body = call("POST", "/after-sales", buyer, {
        "orderId": order_id, "type": "REFUND", "reason": "退款回写联调"
    })
    after_sale_id = (body.get("data") or {}).get("id")
    check("售后申请成功", code(body, status) == 0 and after_sale_id, body)

    query = urllib.parse.urlencode({"approved": "true", "remark": "联调通过"})
    status, body = call("POST", "/after-sales/%d/audit?%s" % (after_sale_id, query), admin)
    check("管理员审核通过", code(body, status) == 0, body)

    status, body = call("GET", "/orders/%d" % order_id, buyer)
    view = (body.get("data") or {}).get("order") or {}
    check("订单退款状态为全额", view.get("refundStatus") == "FULL", view.get("refundStatus"))
    check("订单已退金额等于应付金额", view.get("refundedAmount") == total, (view.get("refundedAmount"), total))

    print("[7] 列表口径")
    status, body = call("GET", "/orders?page=1&size=10", buyer)
    records = (body.get("data") or {}).get("records") or []
    mine = next((item for item in records if item.get("id") == order_id), None)
    check("买家列表带退款状态", mine is not None and mine.get("refundStatus") == "FULL", mine)

    status, body = call("GET", "/seller/orders?page=1&size=20", seller)
    seller_records = (body.get("data") or {}).get("records") or []
    sold = next((item for item in seller_records if item.get("id") == order_id), None)
    check("商家列表回填运单号", sold is not None and sold.get("trackingNo") == "JD" + suffix,
          None if sold is None else sold.get("trackingNo"))
    check("商家列表带退款状态", sold is not None and sold.get("refundStatus") == "FULL",
          None if sold is None else sold.get("refundStatus"))

    print("\n结果：%d 项通过，%d 项失败" % (passed, failed))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

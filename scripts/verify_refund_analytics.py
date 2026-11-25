"""退款流水 / 经营分析 / 积分消息 的真机联调脚本（一次性验证，不进入仓库常规巡检）。"""
import json
import time
import urllib.request
import urllib.error
import urllib.parse

BASE = "http://localhost:8084/api"


def call(method, path, body=None, token=None):
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(BASE + path, data=data, method=method)
    request.add_header("Content-Type", "application/json")
    if token:
        request.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(request, timeout=15) as response:
            return json.loads(response.read().decode())
    except urllib.error.HTTPError as error:
        return json.loads(error.read().decode() or "{}")


def login(username):
    result = call("POST", "/auth/login", {"username": username, "password": "123456", "role": None})
    return result["data"]["token"]


def check(label, ok, detail=""):
    print(("PASS  " if ok else "FAIL  ") + label + ((" -> " + str(detail)) if detail else ""))
    return ok


buyer, seller, admin = login("buyer"), login("seller"), login("admin")
failures = 0

# 1. 下单（单商家）
product = None
for item in call("GET", "/products?page=1&size=50")["data"]["records"]:
    if item["stock"] > 3:
        product = item
        break
address = call("GET", "/users/addresses", token=buyer)["data"][0]
request_no = "verify-%d" % int(time.time())
order = call("POST", "/orders", {"requestNo": request_no, "addressId": address["id"],
                                 "productId": product["id"], "quantity": 2}, buyer)
failures += 0 if check("下单成功", order["code"] == 0, order.get("message")) else 1
order_no, order_id = order["data"]["orderNo"], order["data"]["id"]
amount = order["data"]["totalAmount"]
print("      订单 %s 金额 %s" % (order_no, amount))

# 2. 支付成功 -> 积分 + 消息
paid = call("POST", "/payments/%s/mock" % order_no, token=buyer)
failures += 0 if check("演示支付成功", paid["code"] == 0, paid.get("message")) else 1

points = call("GET", "/users/me/points", token=buyer)["data"]
expected = int(float(amount)) // 10
failures += 0 if check("积分按消费金额发放", points["totalEarned"] >= expected,
                       "累计 %s >= %s" % (points["totalEarned"], expected)) else 1
failures += 0 if check("积分明细含本单", any(e["orderNo"] == order_no for e in points["recent"])) else 1

inbox = call("GET", "/notifications", token=buyer)["data"]
types = {item["orderNo"] + ":" + item["type"] for item in inbox["items"]}
failures += 0 if check("下单消息已落库", order_no + ":ORDER_CREATED" in types) else 1
failures += 0 if check("支付消息已落库", order_no + ":ORDER_PAID" in types) else 1
failures += 0 if check("未读数大于 0", inbox["unread"] > 0, inbox["unread"]) else 1

unread_before = inbox["unread"]
read = call("POST", "/notifications/read-all", token=buyer)
after = call("GET", "/notifications", token=buyer)["data"]
failures += 0 if check("全部已读生效", after["unread"] == 0, "before=%s" % unread_before) else 1

# 3. 售后 -> 审核通过 -> 退款流水
applied = call("POST", "/after-sales", {"orderId": order_id, "type": "REFUND", "reason": "联调验证退款流水"}, buyer)
failures += 0 if check("售后申请成功", applied["code"] == 0, applied.get("message")) else 1
after_sale_id = applied["data"]["id"]
after_sale_no = applied["data"]["afterSaleNo"]

query = urllib.parse.urlencode({"approved": "true", "remark": "联调通过"})
audited = call("POST", "/after-sales/%d/audit?%s" % (after_sale_id, query), token=admin)
failures += 0 if check("管理员审核通过", audited["code"] == 0, audited.get("message")) else 1

# 4. 经营分析口径
admin_stats = call("GET", "/admin/dashboard", token=admin)["data"]["analytics"]
failures += 0 if check("平台退款额包含本单", float(admin_stats["refundAmount"]) >= float(amount),
                       admin_stats["refundAmount"]) else 1
failures += 0 if check("净收入 = 实收 - 实退",
                       round(float(admin_stats["paidAmount"]) - float(admin_stats["refundAmount"]), 2)
                       == round(float(admin_stats["netAmount"]), 2),
                       "%s - %s = %s" % (admin_stats["paidAmount"], admin_stats["refundAmount"], admin_stats["netAmount"])) else 1
failures += 0 if check("7 天走势补齐", len(admin_stats["salesTrend"]) == 7
                       and len(admin_stats["refundTrend"]) == 7) else 1

seller_stats = call("GET", "/seller/dashboard", token=seller)["data"]["analytics"]
print("      商家实收 %s / 退款 %s / 净收入 %s" % (seller_stats["paidAmount"], seller_stats["refundAmount"], seller_stats["netAmount"]))
failures += 0 if check("商家口径为实收减实退",
                       round(float(seller_stats["paidAmount"]) - float(seller_stats["refundAmount"]), 2)
                       == round(float(seller_stats["netAmount"]), 2)) else 1

print("\n结果：%d 项失败" % failures)
print("清理：order_no=%s after_sale_no=%s" % (order_no, after_sale_no))

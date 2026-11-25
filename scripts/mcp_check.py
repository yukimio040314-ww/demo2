"""
MCP 服务端巡检：直接走 stdio 与 java 进程做 JSON-RPC 握手，不依赖任何 MCP 客户端。

为什么要这个脚本：
1. 答辩现场未必装得上 Claude Desktop，这个脚本是等价演示手段；
2. 工具返回是否可读、错误是否以 isError 而不是协议异常返回，只有真跑一次才看得到。

用法：python scripts/mcp_check.py [--jar 路径]
"""

import argparse
import json
import os
import subprocess
import sys
import threading
import time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(ROOT, "scripts"))
import e2e_check as e2e  # noqa: E402

DEFAULT_JAR = os.path.join(ROOT, "mcp-server", "target", "mall-mcp-server.jar")
CASES = []


def record(group, name, passed, detail=""):
    CASES.append((group, name, passed, detail))
    print("  [%s] %-40s %s" % ("PASS" if passed else "FAIL", name, detail))


class McpProcess:
    """一个极简 MCP stdio 客户端：换行分隔的 JSON-RPC。"""

    def __init__(self, jar, base_url, token=None):
        env = dict(os.environ)
        env["MALL_BASE_URL"] = base_url
        env.pop("MALL_TOKEN", None)
        if token:
            env["MALL_TOKEN"] = token
        self.proc = subprocess.Popen(
            ["java", "-jar", jar],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
            env=env, text=True, encoding="utf-8", errors="replace", bufsize=1,
        )
        self.next_id = 1
        self.stderr_lines = []
        threading.Thread(target=self._drain, daemon=True).start()

    def _drain(self):
        for line in self.proc.stderr:
            self.stderr_lines.append(line.rstrip())

    def _send(self, payload):
        self.proc.stdin.write(json.dumps(payload, ensure_ascii=False) + "\n")
        self.proc.stdin.flush()

    def _receive(self, want_id, timeout=25):
        deadline = time.time() + timeout
        while time.time() < deadline:
            line = self.proc.stdout.readline()
            if not line:
                return None
            line = line.strip()
            if not line:
                continue
            try:
                message = json.loads(line)
            except json.JSONDecodeError:
                continue
            if message.get("id") == want_id:
                return message
        return None

    def request(self, method, params=None):
        request_id = self.next_id
        self.next_id += 1
        payload = {"jsonrpc": "2.0", "id": request_id, "method": method}
        if params is not None:
            payload["params"] = params
        self._send(payload)
        return self._receive(request_id)

    def notify(self, method, params=None):
        payload = {"jsonrpc": "2.0", "method": method}
        if params is not None:
            payload["params"] = params
        self._send(payload)

    def call_tool(self, name, arguments):
        response = self.request("tools/call", {"name": name, "arguments": arguments})
        if response is None:
            return None, None
        result = response.get("result") or {}
        text = ""
        for item in result.get("content") or []:
            if item.get("type") == "text":
                text += item.get("text") or ""
        return bool(result.get("isError")), text

    def close(self):
        try:
            self.proc.stdin.close()
        except Exception:
            pass
        try:
            self.proc.wait(timeout=10)
        except subprocess.TimeoutExpired:
            self.proc.kill()
            return False
        return True


def handshake(process):
    response = process.request("initialize", {
        "protocolVersion": "2025-06-18",
        "capabilities": {},
        "clientInfo": {"name": "mcp-check", "version": "1.0"},
    })
    if not response or "result" not in response:
        return False, str(response)[:200]
    process.notify("notifications/initialized")
    return True, (response["result"].get("serverInfo") or {}).get("name", "")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--jar", default=DEFAULT_JAR)
    parser.add_argument("--base-url", default="http://127.0.0.1:8084")
    args = parser.parse_args()

    if not os.path.exists(args.jar):
        print("缺少 jar：%s，请先在 mcp-server 目录执行 mvn package" % args.jar)
        return 2

    # 准备一个真实买家账号，用于订单工具的正面用例
    buyer_name = "mcpcheck%d" % (int(time.time()) % 1000000)
    assert e2e.register(buyer_name)["code"] == 0, "注册测试用户失败"
    buyer_token = e2e.login(buyer_name, "e2epass123")

    print("\n== 1. 握手与工具清单（未配置令牌） ==")
    process = McpProcess(args.jar, args.base_url)
    ok, info = handshake(process)
    record("MCP", "stdio 握手成功", ok, "serverInfo=" + str(info))
    listing = process.request("tools/list")
    tools = ((listing or {}).get("result") or {}).get("tools") or []
    names = sorted(tool.get("name") for tool in tools)
    record("MCP", "暴露 4 个只读工具", names == ["compare_products", "get_product_detail",
                                                "list_my_orders", "search_products"], str(names))
    record("MCP", "每个工具都有参数 schema",
           all(tool.get("inputSchema", {}).get("type") == "object" for tool in tools))

    print("\n== 2. 商品类工具（无需身份） ==")
    error, body = process.call_tool("search_products", {"keyword": "降噪", "maxPrice": 500, "limit": 3})
    record("MCP", "搜索商品成功", error is False and body.startswith("{"), body[:60])
    try:
        records = json.loads(body).get("records") or []
    except Exception:
        records = []
    record("MCP", "搜索结果价格不超上限", all(float(item["price"]) <= 500 for item in records), str(len(records)) + " 件")

    # 对比用例直接用库里的 3 个商品：关键词搜索可能只命中 1 件，不足以触发对比
    compare_ids = [int(row[0]) for row in e2e.sql(
        "SELECT id FROM product WHERE status=1 AND stock>0 ORDER BY id LIMIT 3")]
    error, body = process.call_tool("compare_products", {"productIds": compare_ids})
    record("MCP", "参数对比返回对齐结果", error is False and "specs" in body, body[:60])
    error, body = process.call_tool("compare_products", {"productIds": compare_ids[:1]})
    record("MCP", "对比数量不足时返回可读错误", error is True and "2 到 4" in body, body[:50])

    error, body = process.call_tool("get_product_detail", {"productId": 999999})
    record("MCP", "不存在商品返回 isError", error is True and "不存在" in body, body[:50])

    print("\n== 3. 订单工具（令牌边界） ==")
    error, body = process.call_tool("list_my_orders", {"limit": 5})
    record("MCP", "未配置令牌提示配置而非空列表", error is True and "MALL_TOKEN" in body, body[:60])
    process.close()

    print("\n== 4. 配置令牌后 ==")
    process = McpProcess(args.jar, args.base_url, buyer_token)
    handshake(process)
    error, body = process.call_tool("list_my_orders", {"limit": 5})
    record("MCP", "配置令牌后订单可查", error is False, body[:60])
    process.close()

    print("\n== 5. 过期令牌 ==")
    process = McpProcess(args.jar, args.base_url, "expired.token.value")
    handshake(process)
    error, body = process.call_tool("list_my_orders", {"limit": 5})
    record("MCP", "过期令牌翻译成可读提示", error is True and ("过期" in body or "401" in body), body[:60])
    process.close()

    print("\n== 6. 客户端断开后进程退出 ==")
    process = McpProcess(args.jar, args.base_url)
    handshake(process)
    exited = process.close()
    record("MCP", "关闭 stdin 后进程退出", exited and process.proc.poll() is not None)

    e2e.sql("DELETE FROM user_behavior WHERE user_id=(SELECT id FROM sys_user WHERE username='%s')" % buyer_name)
    e2e.sql("DELETE FROM sys_user WHERE username='%s'" % buyer_name)

    failed = [case for case in CASES if not case[2]]
    print("\n" + "-" * 60)
    print("MCP 巡检：%d/%d 通过，%d 失败" % (len(CASES) - len(failed), len(CASES), len(failed)))
    for group, name, _, detail in failed:
        print("  - [%s] %s %s" % (group, name, detail))
    return 0 if not failed else 1


if __name__ == "__main__":
    sys.exit(main())

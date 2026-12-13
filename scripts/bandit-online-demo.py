# -*- coding: utf-8 -*-
"""LinUCB 在线证据生成：通过真实接口累积反馈，把「只有离线模拟」变成「服务里有可查状态」。

做了什么
    1. 用一批真实知识点 ID 作为候选臂，逐步调用 /v1/mastery 取当前推荐；
    2. 模拟一个学生会按推荐练习并产生掌握度增益（增益用模型里的 ZPD 曲线
       0.03·m·(1−m) 加噪声，与训练/离线评估同一套假设）；
    3. 每一步把增益通过 /v1/bandit/feedback 真实回传，触发 LinUCB 参数更新；
    4. 跑完打印 pulls 数、累计收益、以及反馈前后推荐排序的变化；
    5. 每 200 次服务端自动落盘，重启后 banditLoaded 会变成 true。

需要注意的口径
    这是"在线学习机制的在线证据"，不是真实用户流量：收益来自模拟学生。
    它的价值在于——反馈走的是真实 HTTP、状态真的写进了 outputs/bandit_state.npz，
    重启服务后还能读回来，而离线脚本里那 4 万步只存在于内存。

用法
    python scripts/bandit-online-demo.py --steps 600
    python scripts/bandit-online-demo.py --steps 600 --base http://127.0.0.1:8100
"""
from __future__ import annotations

import argparse
import json
import math
import random
import urllib.request

# 演示库里的真实知识点（数学科目），作为候选臂
KNOWLEDGE_IDS = [
    "40000000-0000-4000-8000-000000000001",  # 导数与极限
    "40000000-0000-4000-8000-000000000002",  # 英语词汇
    "40000000-0000-4000-8000-000000000003",  # 政治理论基础
    "40000000-0000-4000-8000-000000000004",  # 数据结构
    "40000000-0000-4000-8000-000000000005",  # 幂函数
]


def post(base: str, path: str, payload: dict) -> dict:
    data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(base + path, data=data,
                                 headers={"Content-Type": "application/json"}, method="POST")
    with urllib.request.urlopen(req, timeout=60) as resp:
        return json.loads(resp.read().decode("utf-8"))


def get(base: str, path: str) -> dict:
    with urllib.request.urlopen(base + path, timeout=30) as resp:
        return json.loads(resp.read().decode("utf-8"))


def expected_gain(m: float) -> float:
    return 0.03 * m * (1.0 - m)


def mastery_request(user: str, mastery: dict) -> dict:
    """构造一条带历史的请求：历史里每个知识点按当前掌握度决定对错概率。"""
    history = []
    for i, kid in enumerate(KNOWLEDGE_IDS):
        m = mastery[kid]
        history.append({
            "knowledgeId": kid,
            "questionId": f"demo-q-{i}",
            "correct": 1 if random.random() < m else 0,
            "durationMs": random.randint(20_000, 90_000),
            "attemptNo": 1,
        })
    return {
        "userId": user,
        "subjectId": "math",
        "mode": "practice",
        "history": history,
        "candidates": KNOWLEDGE_IDS,
        "topK": 3,
    }


def top_recommendation(base: str, user: str, mastery: dict) -> str | None:
    resp = post(base, "/v1/mastery", mastery_request(user, mastery))
    recs = resp.get("recommendedQuestions") or []
    if not recs:
        return None
    # 推荐项按 rank 排好序，取第一条对应的知识点
    return recs[0].get("knowledgeId")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="http://127.0.0.1:8100")
    ap.add_argument("--steps", type=int, default=600)
    ap.add_argument("--user", default="bandit_demo_user")
    ap.add_argument("--seed", type=int, default=42)
    args = ap.parse_args()

    random.seed(args.seed)
    info0 = get(args.base, "/v1/model/info")
    pulls0 = info0.get("bandit", {}).get("pulls", 0)
    print(f"开始前：bandit pulls={pulls0}，加载状态={info0.get('bandit', {}).get('loaded')}")

    # 模拟学生：每个知识点一个真实掌握度，练习后按 ZPD 曲线增长
    mastery = {kid: random.uniform(0.2, 0.8) for kid in KNOWLEDGE_IDS}
    first_pick = top_recommendation(args.base, args.user, mastery)
    print(f"反馈前的首选推荐：{first_pick[-4:] if first_pick else '无'}")

    total_reward = 0.0
    picked_counts = {kid: 0 for kid in KNOWLEDGE_IDS}
    chosen = first_pick

    for step in range(1, args.steps + 1):
        # 每 25 步重新问一次推荐，其余步沿用上一次（少打点接口）
        if step == 1 or step % 25 == 0 or chosen is None:
            chosen = top_recommendation(args.base, args.user, mastery) or random.choice(KNOWLEDGE_IDS)

        m = mastery[chosen]
        reward = max(0.0, expected_gain(m) + random.gauss(0, 0.0015))
        reward = min(reward, 0.05)

        post(args.base, "/v1/bandit/feedback", {
            "userId": args.user,
            "knowledgeId": chosen,
            "recommended": 1,
            "reward": round(reward, 6),
        })
        mastery[chosen] = min(0.99, m + reward)
        total_reward += reward
        picked_counts[chosen] += 1

        if step % 100 == 0:
            print(f"  已反馈 {step} 步，累计收益 {total_reward:.4f}")

    info1 = get(args.base, "/v1/model/info")
    bandit = info1.get("bandit", {})
    last_pick = top_recommendation(args.base, args.user, mastery)

    print("\n=== 在线反馈结果 ===")
    print(f"bandit pulls：{pulls0} → {bandit.get('pulls')}")
    print(f"加载状态：{bandit.get('loaded')}，落盘次数：{bandit.get('persisted', 'n/a')}")
    print(f"累计模拟收益：{total_reward:.4f}（{args.steps} 步，平均 {total_reward / args.steps:.5f}）")
    print("各知识点被选中次数：" + "，".join(f"{k[-4:]}={v}" for k, v in picked_counts.items()))
    print(f"反馈后首选推荐：{last_pick[-4:] if last_pick else '无'}（反馈前 {first_pick[-4:] if first_pick else '无'}）")
    print("\n口径说明：收益来自模拟学生，但每次反馈都走真实 /v1/bandit/feedback，"
          "状态每 200 次落盘到 model-serving/outputs/bandit_state.npz，重启后仍在。")


if __name__ == "__main__":
    main()

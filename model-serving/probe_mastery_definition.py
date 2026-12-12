"""对比两种掌握度口径的方向性：
A 现状：历史各步预测概率的加权平均（mastery_aggregation）
B 建议：追加一条「下一题占位」，取模型对该占位步的预测（= 现在再答一题答对的概率）
"""
import random
import sys

sys.path.insert(0, ".")

from app.feature_builder import build_features, mastery_aggregation
from app.predictor import get_predictor
from app.schemas import HistoryItem

p = get_predictor()
art = p.art


def make(n=40, seed=7, tail=()):
    rnd = random.Random(seed)
    items = [HistoryItem(knowledgeId="k5", correct=1 if rnd.random() < 0.7 else 0,
                         questionId=f"q{i}", durationMs=30000, attemptNo=1)
             for i in range(n)]
    items += [HistoryItem(knowledgeId="k5", correct=c, questionId=f"t{i}", durationMs=30000,
                          attemptNo=1) for i, c in enumerate(tail)]
    return items


def current(items):
    probs = p.predict_probs(items)
    agg = mastery_aggregation(items, probs.mean(axis=0), art)
    return agg["k5"]["p_model"]


def next_step(items):
    ext = items + [HistoryItem(knowledgeId="k5", correct=0, questionId="__probe__",
                               durationMs=0, attemptNo=1)]
    probs = p.predict_probs(ext)
    return float(probs[:, -1].mean())


cases = {
    "基线 40 步": (),
    "末尾答对 1 题": (1,),
    "末尾答错 1 题": (0,),
    "末尾 3 连对": (1, 1, 1),
    "末尾 3 连错": (0, 0, 0),
}

print(f"{'场景':<16}{'A 现状(加权平均)':>18}{'B 建议(下一题预测)':>20}")
baseA = baseB = None
for name, tail in cases.items():
    items = make(40, 7, tail)
    a, b = current(items), next_step(items)
    if baseA is None:
        baseA, baseB = a, b
    print(f"{name:<16}{a:>18.4f}{b:>20.4f}")

print()
print("方向检查（相对基线）：")
for name, tail in [("答对1题", (1,)), ("答错1题", (0,)), ("3连对", (1, 1, 1)), ("3连错", (0, 0, 0))]:
    items = make(40, 7, tail)
    da = current(items) - baseA
    db = next_step(items) - baseB
    print(f"  {name}: A {da:+.4f} | B {db:+.4f}")

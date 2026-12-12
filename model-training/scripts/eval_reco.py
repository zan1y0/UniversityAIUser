# -*- coding: utf-8 -*-
"""阶段 7 决策层入口：贪心 / 随机 / LinUCB 三策略对比 + IPS 离线评估。

用法:
    # 全流程（约 2-4 分钟）
    python scripts/eval_reco.py

    # 只看贪心基线指标
    python scripts/eval_reco.py --skip-bandit

    # α 敏感性分析（三个值各跑一次）
    python scripts/eval_reco.py --alphas 0.1 0.3 1.0

四个产物:
    outputs/metrics/reco_<track>.json      全部指标
    outputs/figs/reco_greedy_bars.png      贪心 / 随机 / LinUCB 的 HR/NDCG/Recall 对照
    outputs/figs/reco_regret.png           三策略累积平均奖励曲线
    outputs/figs/reco_alpha.png            α 敏感性
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

import numpy as np  # noqa: E402

from kt.bandit import GreedyPolicy, LinUCB, RandomPolicy, online_regret_curve  # noqa: E402
from kt.evaluate import FIGS, METRICS  # noqa: E402
from kt.ope import (bootstrap_ci, ips_estimate, overlap_ratio,  # noqa: E402
                    snips_estimate, target_propensity)
from kt.recommend import evaluate_recommender  # noqa: E402
from kt.simulate import build_mastery_matrix, simulate_logs  # noqa: E402


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--track", choices=["a", "b"], default="b")
    ap.add_argument("--n-students", type=int, default=2000)
    ap.add_argument("--rounds", type=int, default=20)
    ap.add_argument("--k", type=int, default=10)
    ap.add_argument("--alphas", type=float, nargs="+", default=[0.3])
    ap.add_argument("--seed", type=int, default=42)
    ap.add_argument("--skip-bandit", action="store_true")
    args = ap.parse_args()

    print("=" * 60)
    print(f"阶段 7 决策层 | 轨 {args.track.upper()} | {args.n_students} 学生 × {args.rounds} 轮")
    print("=" * 60)

    # ① 生成模拟日志（记录策略 = greedy-softmax）
    logs = simulate_logs(n_students=args.n_students, rounds=args.rounds,
                         seed=args.seed, track=args.track)

    # ② 贪心基线的排序指标（用模拟前的初始状态）
    state = build_mastery_matrix(args.track, args.n_students, args.seed)
    greedy_stat = evaluate_recommender(state, k=args.k)
    print(f"\n[贪心] HR@{args.k}={greedy_stat['hr']}  "
          f"Recall@{args.k}={greedy_stat['recall']}  NDCG@{args.k}={greedy_stat['ndcg']}")

    result: dict = {"track": args.track, "n_students": args.n_students,
                    "rounds": args.rounds, "k": args.k,
                    "log_rows": int(len(logs)),
                    "log_mean_gain": round(float(logs["reward"].mean()), 5),
                    "log_correct_rate": round(float(logs["correct"].mean()), 4),
                    "greedy_offline": greedy_stat,
                    "policies": {}, "alpha_sensitivity": {}}

    if not args.skip_bandit:
        curves = {}
        # ③ 三策略在线对比（各自从同一初始状态出发）
        for tag, maker in (
            ("greedy", lambda: GreedyPolicy()),
            ("random", lambda: RandomPolicy(args.seed)),
            ("linucb", None),
        ):
            if tag == "linucb":
                continue
            st = build_mastery_matrix(args.track, args.n_students, args.seed)
            r = online_regret_curve(maker(), st, rounds=args.rounds, top_k=30)
            result["policies"][tag] = {k: v for k, v in r.items() if k != "curve"}
            curves[tag] = r["curve"]
            print(f"  [{tag:7s}] 平均增益 {r['mean_gain']}  答对率 {r['correct_rate']}  "
                  f"每步遗憾 {r['regret_per_step']}")

        for alpha in args.alphas:
            st = build_mastery_matrix(args.track, args.n_students, args.seed)
            pol = LinUCB(n_arms=len(st["knows"]), d=7, alpha=alpha, reward_scale=1000.0)
            r = online_regret_curve(pol, st, rounds=args.rounds, top_k=30)
            tag = "linucb" if alpha == args.alphas[0] else f"linucb_a{alpha}"
            result["policies"][tag] = {k: v for k, v in r.items() if k != "curve"}
            curves[tag if alpha == args.alphas[0] else f"linucb_a{alpha}"] = r["curve"]
            result["alpha_sensitivity"][str(alpha)] = {
                "mean_gain": r["mean_gain"],
                "correct_rate": r["correct_rate"],
                "regret_per_step": r["regret_per_step"],
                "coverage": r.get("policy_info", {}).get("coverage"),
            }
            print(f"  [linucb α={alpha}] 平均增益 {r['mean_gain']}  答对率 {r['correct_rate']}  "
                  f"每步遗憾 {r['regret_per_step']}  "
                  f"覆盖臂 {r.get('policy_info', {}).get('coverage')}")

        # ④ IPS 离线评估（新策略 = 首个 α 的 LinUCB，日志 = greedy-softmax）
        if result["policies"].get("linucb"):
            st = build_mastery_matrix(args.track, args.n_students, args.seed)
            pol = LinUCB(n_arms=len(st["knows"]), d=7, alpha=args.alphas[0],
                         reward_scale=1000.0)
            # 用日志前 60% 训练，后 40% 评估（避免同一批数据既训练又评估）
            split = int(len(logs) * 0.6)
            tr, ev = logs.iloc[:split], logs.iloc[split:].reset_index(drop=True)
            # 评估子集抽样，控制倾向分重建的计算量
            if len(ev) > 3000:
                ev = ev.sample(n=3000, random_state=args.seed).reset_index(drop=True)

            for i in range(len(tr)):
                x = tr.iloc[i][[f"ctx{j}" for j in range(7)]].to_numpy(dtype="float32")
                pol.update(int(tr.iloc[i]["action"]), x, float(tr.iloc[i]["reward"]))
            pol.refresh()

            target_p = target_propensity(ev, pol, temperature=0.05)
            logged_p = ev["propensity"].to_numpy(dtype="float64")
            reward = ev["reward"].to_numpy(dtype="float64")
            ips = ips_estimate(logged_p, target_p, reward)
            ci = bootstrap_ci(logged_p, target_p, reward)
            snips = snips_estimate(logged_p, target_p, reward)
            ov = overlap_ratio(target_p, logged_p)
            result["ope"] = {"ips": ips, "ci": ci, "snips": snips, "overlap": ov,
                             "eval_rows": int(len(ev)), "train_rows": int(len(tr)),
                             "note": "目标策略为确定性 argmax，评估时用 softmax(T=0.5) 软化以保留重叠"}
            print(f"\n[IPS] {ips['ips']}  95%CI [{ci['ci_low']}, {ci['ci_high']}]  "
                  f"ESS {ips['ess']}（{ips['ess_ratio'] * 100:.1f}%）  "
                  f"重叠度 {ov}  SNIPS {snips}")

        # ⑤ 落盘
        METRICS.mkdir(parents=True, exist_ok=True)
        out = METRICS / f"reco_{args.track}.json"
        out.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
        print(f"\n[产物] {out.name}")

        _plot_report(result, curves, args)
    else:
        METRICS.mkdir(parents=True, exist_ok=True)
        out = METRICS / f"reco_{args.track}.json"
        out.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
        print(f"[产物] {out.name}（仅贪心基线）")


def _plot_report(result: dict, curves: dict, args) -> None:
    from kt.plotting import cn_plt
    plt = cn_plt()
    FIGS.mkdir(parents=True, exist_ok=True)
    tr = args.track.upper()

    # 图 1：贪心 vs 随机 vs LinUCB 的平均奖励
    tags = [t for t in ("greedy", "random", "linucb", "linucb_a0.1", "linucb_a1.0")
            if t in result["policies"]]
    vals = [result["policies"][t]["mean_gain"] for t in tags]
    regs = [result["policies"][t]["regret_per_step"] for t in tags]
    fig, ax = plt.subplots(figsize=(7.5, 4))
    x = np.arange(len(tags))
    ax.bar(x - 0.2, vals, width=0.38, label="平均掌握度增益", color="#4C78A8")
    ax.bar(x + 0.2, regs, width=0.38, label="每步遗憾", color="#E45756")
    for i, (v, g) in enumerate(zip(vals, regs)):
        ax.text(i - 0.2, v, f"{v:.4f}", ha="center", va="bottom", fontsize=8)
        ax.text(i + 0.2, g, f"{g:.4f}", ha="center", va="bottom", fontsize=8)
    ax.set_xticks(x)
    ax.set_xticklabels(tags)
    ax.set_title(f"策略对比：掌握度增益 vs 遗憾（轨 {tr}）")
    ax.legend()
    ax.grid(axis="y", alpha=0.25)
    fig.tight_layout()
    fig.savefig(FIGS / "reco_greedy_bars.png", dpi=140)
    plt.close(fig)

    # 图 2：累积平均奖励曲线
    fig, ax = plt.subplots(figsize=(8, 4.2))
    for tag, cv in curves.items():
        if not cv:
            continue
        steps = [c[0] for c in cv]
        means = [c[1] for c in cv]
        ax.plot(steps, means, label=tag, lw=1.4)
    ax.set_xlabel("交互步数")
    ax.set_ylabel("累积平均奖励")
    ax.set_title(f"三策略累积收益（轨 {tr}）")
    ax.grid(alpha=0.25)
    ax.legend()
    fig.tight_layout()
    fig.savefig(FIGS / "reco_regret.png", dpi=140)
    plt.close(fig)

    # 图 3：α 敏感性
    sens = result.get("alpha_sensitivity") or {}
    if len(sens) >= 2:
        fig, ax = plt.subplots(figsize=(6, 3.8))
        xs = [float(a) for a in sens.keys()]
        ys = [v["mean_gain"] for v in sens.values()]
        ax.plot(xs, ys, "o-", color="#4C78A8")
        for x_, y_ in zip(xs, ys):
            ax.text(x_, y_, f"{y_:.4f}", ha="center", va="bottom", fontsize=8)
        ax.set_xlabel("α（探索强度）")
        ax.set_ylabel("平均掌握度增益")
        ax.set_title(f"α 敏感性（轨 {tr}）")
        ax.grid(alpha=0.25)
        fig.tight_layout()
        fig.savefig(FIGS / "reco_alpha.png", dpi=140)
        plt.close(fig)


if __name__ == "__main__":
    main()

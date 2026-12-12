# -*- coding: utf-8 -*-
"""阶段 6 可信层评估：给已训练好的权重跑 MC-Dropout + ECE + 温度标定。

用法:
    # 有 ID 的正式权重
    python scripts/eval_calib.py --track b --model dkt

    # ID-Free（部署推荐）权重
    python scripts/eval_calib.py --track b --model dkt --ckpt outputs/checkpoints/dkt_b_noid100.pt

产物:
    outputs/metrics/calib_<ckpt名>.json     ECE / Brier / p_std 统计 / 温度 T
    outputs/figs/reliability_<ckpt名>.png   可靠性图（校准前后对照）
    outputs/figs/uncertainty_<ckpt名>.png   不确定性随作答次数的变化
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

import numpy as np  # noqa: E402
import torch  # noqa: E402

from kt.calibrate import (  # noqa: E402
    apply_temperature, brier_score, expected_calibration_error,
    fit_temperature, mc_dropout, mean_logit, plot_reliability, plot_uncertainty_bins,
)
from kt.evaluate import FIGS, METRICS  # noqa: E402
from kt.fusion import (  # noqa: E402
    fusion_summary, plot_fusion_weight, plot_selective, selective_prediction,
    shrinkage_fusion,
)
from kt.graph import build_adj  # noqa: E402
from kt.train import build_all, build_model  # noqa: E402


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--track", choices=["a", "b"], default="b")
    ap.add_argument("--model", choices=["dkt", "gkt", "sakt", "akt"], default="dkt")
    ap.add_argument("--ckpt", default=None,
                    help="权重路径；不填则用 outputs/checkpoints/<model>_<track>.pt")
    ap.add_argument("--n-samples", type=int, default=10)
    ap.add_argument("--batch-size", type=int, default=256)
    ap.add_argument("--device", default=None)
    args = ap.parse_args()

    dev = args.device or ("cuda" if torch.cuda.is_available() else "cpu")
    ckpt_path = Path(args.ckpt) if args.ckpt else \
        Path(__file__).resolve().parents[1] / "outputs" / "checkpoints" / f"{args.model}_{args.track}.pt"
    if not ckpt_path.exists():
        raise FileNotFoundError(f"未找到权重 {ckpt_path}")

    ckpt = torch.load(ckpt_path, map_location=dev, weights_only=False)
    meta = ckpt["meta"]
    # 早期权重（如阶段 4 的 dkt_b.pt）meta 里没有 model / split_seed / drop_id_p，统一兜底
    model_name = meta.get("model") or args.model
    field = meta.get("field", "knowledge_id")
    max_len = meta.get("max_len", 100)
    hidden = meta.get("hidden", 128)
    dropout = meta.get("dropout", 0.3)
    drop_id_p = float(meta.get("drop_id_p", 0.0))
    n_items = int(meta["n_items"])

    print(f"[权重] {ckpt_path.name}  模型={model_name}  隐藏维={hidden}  "
          f"drop_id_p={drop_id_p}  split_seed={meta.get('split_seed', 42)}")

    data = build_all(args.track, field, max_len, args.batch_size)
    adj = build_adj(args.track, n_items, "prereq") if args.model == "gkt" else None
    model = build_model(args.model, n_items, adj, hidden, dropout).to(dev)
    model.load_state_dict(ckpt["state_dict"])
    print(f"[装配] val {len(data['ld_va'].dataset)} 序列  test {len(data['ld_te'].dataset)} 序列")

    # ① 验证集上做 MC-Dropout，拟合温度（标定参数只能用验证集，不能用测试集）
    print(f"\n[MCD] 验证集 {args.n_samples} 次采样…")
    val_mc = mc_dropout(model, data["ld_va"], dev, args.n_samples, drop_id_p)
    tfit = fit_temperature(mean_logit(val_mc["logits"]), val_mc["y"])
    print(f"  温度 T = {tfit['temperature']}（验证集 NLL {tfit['best_nll']}）")

    # ② 测试集上做 MC-Dropout，应用温度
    print(f"[MCD] 测试集 {args.n_samples} 次采样…")
    test_mc = mc_dropout(model, data["ld_te"], dev, args.n_samples, drop_id_p)
    p_before = test_mc["p_mean"]
    p_after = apply_temperature(mean_logit(test_mc["logits"]), tfit["temperature"])
    y, cnt = test_mc["y"], test_mc["cnt"]

    ece_b = expected_calibration_error(y, p_before)
    ece_a = expected_calibration_error(y, p_after)
    bs_b = brier_score(y, p_before)
    bs_a = brier_score(y, p_after)

    from sklearn.metrics import roc_auc_score
    auc_b = round(float(roc_auc_score(y, p_before)), 4)
    auc_a = round(float(roc_auc_score(y, p_after)), 4)

    # ③ 不确定性按"该知识点作答次数"分档：次数越多应当越自信
    edges = [(0, 5), (5, 10), (10, 20), (20, 50), (50, 100), (100, 10 ** 9)]
    by_cnt = {}
    for lo, hi in edges:
        sel = (cnt >= lo) & (cnt < hi)
        if sel.sum() < 30:
            by_cnt[f"{lo}-{hi}"] = {"n": int(sel.sum()), "note": "样本不足"}
            continue
        by_cnt[f"{lo}-{hi}"] = {
            "n": int(sel.sum()),
            "p_std_mean": round(float(test_mc["p_std"][sel].mean()), 4),
            "auc": round(float(roc_auc_score(y[sel], p_before[sel])
                               ) if 0 < y[sel].sum() < sel.sum() else 0.0, 4),
        }

    # ④ 收缩融合：模型 × 规则按可信度加权
    fused = shrinkage_fusion(p_after, test_mc["p_std"], cnt, test_mc["rule_rate"])
    fus_stat = fusion_summary(fused, y)

    # ⑤ 选择性预测：最自信的 50% / 80% / 100%
    sel_stat = selective_prediction(y, p_after, test_mc["p_std"])

    summary = {
        "ckpt": ckpt_path.name,
        "model": model_name,
        "track": args.track,
        "drop_id_p": drop_id_p,
        "n_samples": args.n_samples,
        "temperature": tfit["temperature"],
        "val_nll": tfit["best_nll"],
        "test": {
            "n": int(len(y)),
            "auc_before": auc_b,
            "auc_after": auc_a,
            "ece_before": ece_b["ece"],
            "ece_after": ece_a["ece"],
            "brier_before": bs_b,
            "brier_after": bs_a,
            "p_std_mean": round(float(test_mc["p_std"].mean()), 4),
            "p_std_p50": round(float(np.percentile(test_mc["p_std"], 50)), 4),
            "p_std_p90": round(float(np.percentile(test_mc["p_std"], 90)), 4),
        },
        "ece_bins_before": ece_b["bins"],
        "ece_bins_after": ece_a["bins"],
        "uncertainty_by_count": by_cnt,
        "fusion": fus_stat,
        "selective": sel_stat,
    }

    METRICS.mkdir(parents=True, exist_ok=True)
    out = METRICS / f"calib_{ckpt_path.stem}.json"
    out.write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")

    FIGS.mkdir(parents=True, exist_ok=True)
    stem = ckpt_path.stem
    plot_reliability(y, p_before, p_after, FIGS / f"reliability_{stem}.png",
                     f"{model_name} 轨 {args.track.upper()} 可靠性图", ece_b["ece"], ece_a["ece"])
    plot_uncertainty_bins(test_mc["p_std"], cnt, FIGS / f"uncertainty_{stem}.png",
                          f"{model_name} 轨 {args.track.upper()} 不确定性 vs 作答次数")
    plot_fusion_weight(fused["w"], cnt, FIGS / f"fusion_w_{stem}.png",
                       f"收缩融合权重 w 随样本数变化（轨 {args.track.upper()}）")
    plot_selective(sel_stat, FIGS / f"selective_{stem}.png",
                   f"选择性预测：覆盖率 vs 精度（轨 {args.track.upper()}）")

    print(f"\n[结果] test AUC={auc_b}（温度标定不改变 AUC，只改概率口径）")
    print(f"       ECE  {ece_b['ece']} → {ece_a['ece']}   Brier {bs_b} → {bs_a}")
    print(f"       p_std 均值 {summary['test']['p_std_mean']}  "
          f"P50 {summary['test']['p_std_p50']}  P90 {summary['test']['p_std_p90']}")
    print(f"       [融合] w 均值 {fus_stat['w_mean']}  来源 {fus_stat['sources']}  "
          f"融合后 AUC {fus_stat.get('auc_fused')}")
    print(f"       [选择性] " + "  ".join(
        f"{k}: acc={v['acc']}" for k, v in sel_stat.items()))
    print(f"       产物: {out.name} / reliability_{stem}.png / uncertainty_{stem}.png / "
          f"fusion_w_{stem}.png / selective_{stem}.png")


if __name__ == "__main__":
    main()

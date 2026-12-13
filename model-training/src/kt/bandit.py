# -*- coding: utf-8 -*-
"""LinUCB（Linear Upper Confidence Bound，线性置信区间上限）推荐器。

核心公式:
    score_a = θ_aᵀx + α · sqrt(xᵀ A_a⁻¹ x)
              └─利用─┘   └─────探索─────┘

    A_a = Σ x xᵀ + I          每个臂的上下文协方差
    b_a = Σ r x               每个臂的奖励加权上下文
    θ_a = A_a⁻¹ b_a           岭回归闭式解

为什么这样能平衡探索与利用:
    - 推荐过的臂样本多 → A_a 大 → A_a⁻¹ 小 → 不确定性项小 → 靠 θᵀx 取胜（利用）
    - 没推荐过的臂样本少 → A_a ≈ I → 不确定性项大 → 即使预测分低也会被考虑（探索）
    冷启动时 A_a = I，天然带高不确定性，无需额外的 ε-greedy 技巧。

复杂度:
    每臂维护 d×d 矩阵（d=7），719 个臂 ≈ 719×49 个浮点，内存可忽略。
    打分时对每个候选臂做一次 6×6 求逆，可预先缓存 A_a⁻¹。
"""
from __future__ import annotations

import numpy as np


class LinUCB:
    def __init__(self, n_arms: int, d: int = 7, alpha: float = 0.3, l2: float = 1.0,
                 reward_scale: float = 1.0):
        self.n_arms = n_arms
        self.d = d
        self.alpha = alpha
        self.l2 = l2
        # 掌握度增益是 0.003 量级，不缩放的话 θ 会小到学不动（θᵀx 与探索项量级失衡）
        self.reward_scale = reward_scale
        self.A = np.tile(np.eye(d) * l2, (n_arms, 1, 1))    # [K, d, d]
        self.b = np.zeros((n_arms, d), dtype="float64")
        self._theta = np.zeros((n_arms, d), dtype="float64")
        self._Ainv = np.tile(np.eye(d), (n_arms, 1, 1))
        self.n_pulls = np.zeros(n_arms, dtype=int)
        self._dirty = np.zeros(n_arms, dtype=bool)

    # ---------------------------------------------------------- 打分
    def scores(self, X: np.ndarray, arms: np.ndarray) -> np.ndarray:
        """对每个候选臂批量打分：θᵀx_a + α·sqrt(x_aᵀA⁻¹x_a)。

        X 形状 [n, d]，与 arms 一一对应——上下文是**逐臂**的（掌握度、样本数等
        都随知识点变化），不能所有臂共用一个向量。
        """
        X = np.atleast_2d(np.asarray(X, dtype="float64"))
        A_inv = self._Ainv[arms]                       # [n, d, d]
        theta = self._theta[arms]                      # [n, d]
        mean = np.einsum("ni,ni->n", theta, X)         # [n]
        tmp = np.einsum("nij,nj->ni", A_inv, X)        # [n, d]
        var = np.einsum("ni,ni->n", tmp, X)            # [n]
        bonus = self.alpha * np.sqrt(np.maximum(var, 0.0))
        return mean + bonus

    def select(self, X: np.ndarray, arms: np.ndarray) -> int:
        s = self.scores(X, arms)
        return int(arms[int(np.argmax(s))])

    def select_topk(self, X: np.ndarray, arms: np.ndarray, k: int = 10) -> np.ndarray:
        s = self.scores(X, arms)
        order = np.argsort(-s)[:k]
        return arms[order]

    # ---------------------------------------------------------- 更新
    def update(self, arm: int, x: np.ndarray, reward: float) -> None:
        self.A[arm] += np.outer(x, x)
        self.b[arm] += reward * self.reward_scale * x
        self.n_pulls[arm] += 1
        self._dirty[arm] = True

    def refresh(self) -> None:
        """把标记为脏的臂重算 θ 与 A⁻¹（批量，避免每次更新都求逆）。"""
        idx = np.where(self._dirty)[0]
        if len(idx) == 0:
            return
        self._Ainv[idx] = np.linalg.inv(self.A[idx])
        self._theta[idx] = np.einsum("nij,nj->ni", self._Ainv[idx], self.b[idx])
        self._dirty[idx] = False

    # ---------------------------------------------------------- 诊断
    def info(self) -> dict:
        return {
            "n_arms": self.n_arms,
            "d": self.d,
            "alpha": self.alpha,
            "pulled_arms": int((self.n_pulls > 0).sum()),
            "coverage": round(float((self.n_pulls > 0).mean()), 4),
            "top_pulled": int(self.n_pulls.max()),
            "mean_pulls_per_pulled_arm": round(
                float(self.n_pulls[self.n_pulls > 0].mean()) if (self.n_pulls > 0).any() else 0.0, 2),
        }


def expected_gain(m: float, gain_up: float = 0.06, loss_down: float = 0.03) -> float:
    """掌握度 m 的知识点，作答一次的期望掌握度增益。

    g(m) = m·gain_up·(1−m) − (1−m)·loss_down·m = (gain_up − loss_down)·m·(1−m)
    在 m = 0.5 处最大 —— 即"最近发展区（ZPD）"。
    """
    return (gain_up - loss_down) * m * (1.0 - m)


def online_regret_curve(policy, state: dict, rounds: int = 20, top_k: int = 30,
                        refresh_every: int = 50) -> dict:
    """在模拟环境里在线跑一个策略，记录累积**掌握度增益**与相对最优的遗憾。

    奖励 = 本次作答带来的掌握度变化，不是答对与否。
    最优 = 候选池里期望增益最大的臂（m 最接近 0.5）。

    policy 需具备 select(X, arms) 与 update(arm, x, reward) 接口。
    """
    from .simulate import _build_ctx

    mastery, n_attempt = state["mastery"], state["n_attempt"]
    S = len(mastery)
    rng = state["rng"]
    last_round = np.full(mastery.shape, -1.0, dtype="float32")
    recent = np.full(mastery.shape, -1.0, dtype="float32")

    cum_reward, cum_opt, cum_correct = 0.0, 0.0, 0
    curve = []
    step = 0
    for r in range(rounds):
        for i in range(S):
            cand = np.where(n_attempt[i] > 0)[0]
            if len(cand) == 0:
                continue
            # 只把"最需要练"的前 top_k 个作为候选，降低决策空间（也与记录策略口径一致）
            order = cand[np.argsort(mastery[i, cand])]
            pool = order[:top_k]

            # 逐臂构建上下文矩阵 [n, 6]
            X = np.stack([_build_ctx(i, int(a), state, last_round, r, recent) for a in pool])
            arm = policy.select(X, pool)
            ctx_arm = _build_ctx(i, arm, state, last_round, r, recent)

            # 最优基准：候选池里期望增益最大的臂（用更新前的掌握度）
            cum_opt += max(expected_gain(float(mastery[i, a])) for a in pool)

            m_before = float(mastery[i, arm])
            correct = int(rng.random() < m_before)
            if correct:
                mastery[i, arm] += 0.06 * (1.0 - mastery[i, arm])
            else:
                mastery[i, arm] -= 0.03 * mastery[i, arm]
            mastery[i, arm] = float(np.clip(mastery[i, arm], 0.01, 0.99))
            gain = float(mastery[i, arm] - m_before)

            if hasattr(policy, "update"):
                policy.update(arm, ctx_arm, gain)
            step += 1
            if step % refresh_every == 0 and hasattr(policy, "refresh"):
                policy.refresh()

            n_attempt[i, arm] += 1
            last_round[i, arm] = r
            recent[i, arm] = correct

            cum_reward += gain
            cum_correct += correct
            curve.append((step, cum_reward / step, (cum_opt - cum_reward) / max(step, 1)))

    if hasattr(policy, "refresh"):
        policy.refresh()
    return {
        "mean_gain": round(float(cum_reward / max(len(curve), 1)), 5),
        "correct_rate": round(float(cum_correct / max(len(curve), 1)), 4),
        "regret_per_step": round(float((cum_opt - cum_reward) / max(len(curve), 1)), 5),
        "n_steps": len(curve),
        "curve": curve[-200:],       # 只留尾部，避免 JSON 过大
        "policy_info": policy.info() if hasattr(policy, "info") else {},
    }


class GreedyPolicy:
    """贪心策略包装（作为累积收益曲线的对照）。"""

    def __init__(self):
        self.pulled = {}

    def select(self, X: np.ndarray, arms: np.ndarray) -> int:
        return int(arms[0])          # pool 已按掌握度升序，取第一个最低的

    def update(self, arm: int, x: np.ndarray, reward: float) -> None:
        self.pulled[arm] = self.pulled.get(arm, 0) + 1

    def info(self) -> dict:
        return {"pulled_arms": len(self.pulled)}


class RandomPolicy:
    def __init__(self, seed: int = 42):
        self.rng = np.random.default_rng(seed)

    def select(self, X: np.ndarray, arms: np.ndarray) -> int:
        return int(self.rng.choice(arms))

    def update(self, arm: int, x: np.ndarray, reward: float) -> None:
        pass

    def info(self) -> dict:
        return {"n_arms": -1}

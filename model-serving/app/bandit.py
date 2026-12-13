# -*- coding: utf-8 -*-
"""LinUCB（线性上置信界）在线推荐，服务端版本。

臂 = 知识点。上下文 7 维：
    [mastery, log1p(n), recent3_acc, global_acc, log1p(距上次步数), difficulty, zpd]
    第 7 维 zpd = 1 − |2m − 1|，让线性模型能表达 g(m)=0.03·m·(1−m) 的二次收益。

奖励量级只有 0.003，因此 update 时乘 reward_scale=1000 把量级拉到与特征同阶，
否则 θ = A⁻¹b 小到学不动（阶段 7 首版就踩了这个坑）。
"""
from __future__ import annotations

import zlib

import numpy as np

from .config import (BANDIT_ALPHA, BANDIT_DIM, PERSIST_EVERY, REWARD_SCALE)


def expected_gain(m: float) -> float:
    """本次练习的期望掌握度增益，顶点在 m=0.5（最近发展区）。"""
    return 0.03 * m * (1.0 - m)


def zpd_fit(m: float) -> float:
    return 1.0 - abs(2.0 * m - 1.0)


def _solve_spd_batch(A: np.ndarray, B: np.ndarray) -> np.ndarray:
    """批量解 A·X = B，A 为 [k,d,d] 对称正定，B 为 [k,d]，返回 [k,d]。

    为什么自己写而不用 np.linalg.solve/inv：
        A = I·λ + Σxxᵀ 天然对称正定，d 只有 7。而 Windows + MKL 环境下，
        np.linalg.solve 与 inv 最终都落到 LAPACK 的 dgesv/dgetrf，且是在 FastAPI
        的 anyio 工作线程里被调用 —— 这种调用模式会累积到进程级 abort
        （Fatal Python error: Aborted，pytest 里表现为最后一个用例整进程被杀，
        根本抓不到 Python 异常，设 MKL_NUM_THREADS=1 也没能拦住）。
        Cholesky 分解 + 前代/回代全是逐元素的 numpy 运算，不触发任何 BLAS/LAPACK；
        d=7 时手写开销可忽略（十几行向量化循环，微秒级）。
    """
    k, d, _ = A.shape
    L = np.zeros_like(A)
    for i in range(d):
        s = A[:, i, i].copy()
        for j in range(i):
            s -= L[:, i, j] * L[:, i, j]
        L[:, i, i] = np.sqrt(np.maximum(s, 1e-12))
        for r in range(i + 1, d):
            t = A[:, r, i].copy()
            for j in range(i):
                t -= L[:, r, j] * L[:, i, j]
            L[:, r, i] = t / L[:, i, i]
    Y = np.zeros_like(B)
    for i in range(d):
        t = B[:, i].copy()
        for j in range(i):
            t -= L[:, i, j] * Y[:, j]
        Y[:, i] = t / L[:, i, i]
    X = np.zeros_like(B)
    for i in range(d - 1, -1, -1):
        t = Y[:, i].copy()
        for j in range(i + 1, d):
            t -= L[:, j, i] * X[:, j]
        X[:, i] = t / L[:, i, i]
    return X


class LinUCB:
    def __init__(self, arm_ids: list[str], alpha: float = BANDIT_ALPHA,
                 d: int = BANDIT_DIM, l2: float = 1.0,
                 reward_scale: float = REWARD_SCALE):
        self.arm_ids = list(arm_ids)
        self.arm_index = {a: i for i, a in enumerate(self.arm_ids)}
        self.n_arms = len(self.arm_ids)
        self.d = d
        self.alpha = alpha
        self.reward_scale = reward_scale
        self.A = np.tile(np.eye(d) * l2, (self.n_arms, 1, 1))
        self.b = np.zeros((self.n_arms, d), dtype="float64")
        self.n_pulls = np.zeros(self.n_arms, dtype=int)
        # 奖励基准线：只用绝对奖励更新时 b 会累积到 ~reward*scale 的量级，
        # 剥削项 θ·x 远大于探索项，UCB 会永久锁死在一个臂上。
        # 这里改成为「相对自身历史均值的优势」更新：b 的期望回到 0，
        # 探索项重新起作用，推荐才会在不同知识点之间轮转。
        self.r_mean = 0.0
        self.r_count = 0

    # ------------------------------------------------------------ 打分
    def scores(self, x: np.ndarray, arms: list[int]) -> np.ndarray:
        if len(arms) == 0:
            return np.zeros(0)
        A = np.ascontiguousarray(self.A[arms])
        b = np.ascontiguousarray(self.b[arms])
        d = self.d
        n = len(arms)
        # theta = A⁻¹b；xᵀA⁻¹x 由解 A·v = x 再取 xᵀv 得到（A 对称正定，两者等价）。
        # 全程走 _solve_spd_batch 与逐元素乘加，不碰 BLAS/LAPACK：Windows+MKL 下
        # np.linalg.solve 在 anyio 工作线程里会触发进程级 abort（详见该函数注释）。
        theta = _solve_spd_batch(A, b)
        v = _solve_spd_batch(A, np.tile(x.astype(np.float64, copy=False), (n, 1)))
        exploit = (theta * x).sum(axis=1)
        explore = self.alpha * np.sqrt(np.maximum((v * x).sum(axis=1), 0.0))
        return exploit + explore

    def select_topk(self, x: np.ndarray, arms: list[int], k: int) -> list[tuple[int, float]]:
        s = self.scores(x, arms)
        order = np.argsort(-s)[:k]
        return [(int(arms[i]), float(s[i])) for i in order]

    # ------------------------------------------------------------ 更新
    def update(self, arm_id: str, x: np.ndarray, reward: float) -> None:
        i = self.arm_index.get(arm_id)
        if i is None:
            return
        # 先用「优势」而不是绝对奖励：减去指数滑动均值，使 b 期望为 0
        self.r_count += 1
        if self.r_count == 1:
            self.r_mean = float(reward)
        else:
            self.r_mean = 0.98 * self.r_mean + 0.02 * float(reward)
        advantage = float(reward) - self.r_mean
        self.A[i] += np.outer(x, x)
        self.b[i] += advantage * self.reward_scale * x
        self.n_pulls[i] += 1

    # ------------------------------------------------------------ 持久化
    def save(self, path) -> bool:
        try:
            path.parent.mkdir(parents=True, exist_ok=True)
            np.savez_compressed(
                path, A=self.A, b=self.b, n_pulls=self.n_pulls,
                arm_ids=np.array(self.arm_ids, dtype=object),
                alpha=self.alpha, d=self.d, reward_scale=self.reward_scale,
                r_mean=np.array(self.r_mean), r_count=np.array(self.r_count),
                allow_pickle=True,
            )
            return True
        except Exception:
            return False

    def load(self, path) -> bool:
        try:
            if not path.exists():
                return False
            z = np.load(path, allow_pickle=True)
            saved_ids = [str(x) for x in z["arm_ids"]]
            if saved_ids != self.arm_ids:
                # 词表变了就不复用旧状态，避免臂错位
                return False
            self.A = z["A"]
            self.b = z["b"]
            self.n_pulls = z["n_pulls"]
            if "r_mean" in z:
                self.r_mean = float(z["r_mean"])
                self.r_count = int(z["r_count"])
            return True
        except Exception:
            return False


class BanditService:
    """包一层：反馈计数 + 每 200 次落盘。"""

    def __init__(self, arm_ids: list[str], state_path):
        self.state_path = state_path
        self.bandit = LinUCB(arm_ids)
        self.loaded = self.bandit.load(state_path)
        self.pending = 0
        self.total = 0

    def arm_of(self, knowledge_id: str) -> str:
        """把外部知识点 ID 映射到 LinUCB 的某个臂。

        训练词表是 k0..k718，后端知识点是 UUID，两套 ID 空间没有天然对应关系。
        已知 ID 直接使用；未知 ID 用 crc32 稳定散列落到固定槽位。

        必须"稳定"：如果每次反馈都当新臂，A 永远停在 I、b 永远为 0，
        在线学习等于没有发生（阶段 9 联调时 banditPulls 一直是 0 就是这个原因）。
        代价是不同知识点可能散列到同一臂，719 个槽位对几百个知识点足够稀疏。
        """
        if knowledge_id in self.bandit.arm_index:
            return knowledge_id
        slot = zlib.crc32(knowledge_id.encode("utf-8")) % self.bandit.n_arms
        return self.bandit.arm_ids[slot]

    def feedback(self, knowledge_id: str, x: np.ndarray, reward: float) -> dict:
        self.bandit.update(self.arm_of(knowledge_id), x, reward)
        self.pending += 1
        self.total += 1
        persisted = False
        if self.pending >= PERSIST_EVERY:
            persisted = self.bandit.save(self.state_path)
            if persisted:
                self.pending = 0
        return {"pulls": int(self.bandit.n_pulls.sum()), "persisted": persisted}

    def persist(self) -> bool:
        ok = self.bandit.save(self.state_path)
        if ok:
            self.pending = 0
        return ok

    def info(self) -> dict:
        return {"loaded": self.loaded, "pulls": int(self.bandit.n_pulls.sum()),
                "arms": self.bandit.n_arms, "pending": self.pending}

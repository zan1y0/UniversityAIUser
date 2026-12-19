#!/usr/bin/env bash
# 幂等确保 Flink 学习推荐作业处于运行或恢复状态。
# 已存在作业（包括 HA 恢复中的作业）时跳过；不存在时提交一份。
set -euo pipefail

FLINK_BIN=/opt/flink/bin/flink
JOBMANAGER="${FLINK_JOBMANAGER:-jobmanager:8081}"
JOB_NAME=learning-recommendation-job
JOB_JAR=/jobs/learning-recommendation-job.jar
SAVEPOINT="${FLINK_JOB_SAVEPOINT:-}"
GRACE_SECONDS="${FLINK_RECOVERY_GRACE_SECONDS:-15}"
LIST_OUTPUT=/tmp/learning-job-list.txt
LIST_ERROR=/tmp/learning-job-list.err

log() {
  printf '[ensure-learning-job] %s\n' "$*"
}

if [[ ! -f "$JOB_JAR" ]]; then
  log "作业 jar 不存在：$JOB_JAR"
  log "请先执行 mvn -f flink/learning-recommendation-job/pom.xml package"
  exit 1
fi

# 等待 JobManager REST 可用。
for attempt in $(seq 1 60); do
  if "$FLINK_BIN" list -r -m "$JOBMANAGER" >"$LIST_OUTPUT" 2>"$LIST_ERROR"; then
    break
  fi
  if [[ "$attempt" -eq 60 ]]; then
    cat "$LIST_ERROR" >&2
    log "JobManager 不可达：$JOBMANAGER"
    exit 1
  fi
  sleep 2
done

# 给 ZooKeeper HA 留出恢复作业的时间，避免把恢复中的作业误判为缺失。
sleep "$GRACE_SECONDS"

if "$FLINK_BIN" list -r -m "$JOBMANAGER" 2>/dev/null | grep -Fq "$JOB_NAME"; then
  log "已存在作业 $JOB_NAME，跳过重复提交"
  exit 0
fi

args=(run -d -m "$JOBMANAGER")
if [[ -n "$SAVEPOINT" ]]; then
  log "从 savepoint 恢复：$SAVEPOINT"
  args+=(-s "$SAVEPOINT")
fi
args+=(
  -c com.kaoyan.ai.flink.LearningRecommendationJob
  "$JOB_JAR"
  --bootstrap kafka:9092
  --checkpoint file:///opt/flink/state/checkpoints
  --parallelism 2
)

log "提交学习推荐作业"
"$FLINK_BIN" "${args[@]}"
log "作业已提交"

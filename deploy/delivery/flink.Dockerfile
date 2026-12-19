FROM flink:1.20.0-scala_2.12-java17
COPY learning-recommendation-job.jar /jobs/learning-recommendation-job.jar
COPY ensure-learning-job.sh /scripts/ensure-learning-job.sh

// 从 contracts/openapi.json 生成；禁止手工修改。
export const CONTRACT_VERSION = '1.11.0-unified-contract';
export type SecurityHandshake = {
  token: string;
  key: string;
  algorithm: 'AES-256-GCM';
  ttlSeconds: number;
};
export type ResponseHandshake = {
  code: 'OK';
  message: string;
  data: SecurityHandshake;
  traceId: string;
};
export type Source = {
  title: string;
  url: string;
  publisher: string;
  publishedAt: string | null;
  retrievedAt: string;
  version: string;
};
export type CurrentUser = { id: string; loginName: string; displayName: string };
export type Baseline = { subjectId: string; score: number; maxScore: number };
export type Profile = {
  user: CurrentUser;
  undergraduateMajor: string;
  targetProgramId: string | null;
  targetDate: string | null;
  dailyMinutes: number;
  timezone: 'Asia/Shanghai';
  baseline: Baseline[];
  activePlanId: string | null;
  version: number;
};
export type ProfileInput = {
  undergraduateMajor: string;
  targetProgramId: string | null;
  targetDate: string | null;
  dailyMinutes: number;
  timezone: 'Asia/Shanghai';
  baseline: Baseline[];
  version: number;
};
export type Csrf = { token: string; headerName: 'X-CSRF-Token' };
export type LoginInput = { email: string; password: string };
export type File = {
  id: string;
  purpose: 'qaImage' | 'avatarAudio' | 'interviewAudio' | 'attachment';
  mimeType: string;
  sizeBytes: number;
  durationSeconds: number | null;
  originalName?: string | null;
  createdAt: string;
};
export type FileInput = {
  file: string;
  purpose: 'qaImage' | 'avatarAudio' | 'interviewAudio' | 'attachment';
};
export type Option = { id: string; text: string };
export type Question = {
  id: string;
  versionId: string;
  subjectId: string;
  knowledgeId: string;
  kind: 'singleChoice' | 'multipleChoice' | 'text' | 'numeric';
  stem: string;
  options: Option[];
  difficulty: 'easy' | 'medium' | 'hard';
  maxScore: number;
  sources: Source[];
  knowledgeVersion?: number | null;
  difficultyGrade?: ('easy' | 'medium' | 'hard') | null;
};
export type Answer =
  | { kind: 'singleChoice'; optionId: string }
  | { kind: 'multipleChoice'; optionIds: string[] }
  | { kind: 'text'; content: string }
  | { kind: 'numeric'; value: string };
export type KnowledgeNode = {
  id: string;
  parentId: string | null;
  name: string;
  depth: number;
  order: number;
  subjectId: string;
  prerequisiteIds?: string[] | null;
  category?: ('concept' | 'calculation' | 'memorization') | null;
  level?: number | null;
  knowledgeVersion?: number | null;
};
export type KnowledgeTree = {
  subjectId: string;
  examType: string;
  year?: number;
  edition: string;
  nodes: KnowledgeNode[];
  sources: Source[];
  scope?: 'discipline';
  discipline?:
    | 'computer'
    | 'electronicInformation'
    | 'education'
    | 'educationMaster'
    | 'economics'
    | 'finance'
    | 'appliedStatistics'
    | 'taxation'
    | 'internationalBusiness'
    | 'insurance'
    | 'assetValuation'
    | 'managementJoint'
    | 'management'
    | 'statistics'
    | 'law'
    | 'politicalScience'
    | 'marxism'
    | 'sociology'
    | 'publicSecurity'
    | 'psychology'
    | 'sport'
    | 'internationalChinese'
    | 'chinese'
    | 'foreignLanguages'
    | 'journalism'
    | 'historyStudies'
    | 'archaeology'
    | 'arts'
    | 'philosophy'
    | 'mathematics'
    | 'physics'
    | 'chemistry'
    | 'geographyEarth'
    | 'lifeScience'
    | 'biomedicalEngineering'
    | 'mechanicsMechanical'
    | 'energyElectrical'
    | 'materialsChemical'
    | 'textileLight'
    | 'civilArchitecture'
    | 'transport'
    | 'surveying'
    | 'environment'
    | 'resources'
    | 'safety'
    | 'food'
    | 'aerospaceDefense'
    | 'agronomy'
    | 'animalVeterinary'
    | 'forestry'
    | 'agricultureMaster'
    | 'military'
    | 'clinicalMedicine'
    | 'basicMedicine'
    | 'tcm'
    | 'stomatology'
    | 'publicHealth'
    | 'pharmacy'
    | 'chinesePharmacy'
    | 'nursing'
    | 'medicalTechnology';
  curriculumVersion?: string;
  name?: string;
};
export type Explanation = {
  kind: 'explanation';
  title: string;
  summary: string;
  steps: string[];
  hints: string[];
  method: string;
  sources: Source[];
  modelVersion: string;
};
export type StudyFeedback = {
  kind: 'studyFeedback';
  taskType:
    | 'vocabulary'
    | 'sentence'
    | 'composition'
    | 'syllabus'
    | 'prediction'
    | 'recitation'
    | 'currentAffairs'
    | 'derivation'
    | 'classification'
    | 'guidance';
  content: string;
  corrections: string[];
  suggestions: string[];
  sources: Source[];
  modelVersion: string;
};
export type AvatarAsset = {
  shapeId: string;
  name: string;
  previewUrl: string;
  assetUrl: string;
  actionCodes: ('idle' | 'speak' | 'encourage' | 'remind' | 'celebrate')[];
  voices: string[];
};
export type AvatarPreferences = {
  shapeId: string;
  mode: 'scholar' | 'gentle' | 'strict';
  voice: string;
  reminderTime: string;
  version: number;
};
export type AvatarInteractionInput =
  { text: string; contextId: string } | { fileId: string; contextId: string };
export type AvatarInteraction = {
  kind: 'avatarInteraction';
  text: string;
  transcript: string | null;
  audioFileId: string | null;
  actionCode: 'idle' | 'speak' | 'encourage' | 'remind' | 'celebrate';
  sources: Source[];
  modelVersion: string;
};
export type Checkin = { id: string; localDate: string; streakDays: number; createdAt: string };
export type ReminderPreferences = {
  enabled: boolean;
  time: string;
  mode: 'scholar' | 'gentle' | 'strict';
  version: number;
};
export type Supervision = {
  date: string;
  plannedTasks: number;
  completedTasks: number;
  overdueTaskIds: string[];
  message: string;
  mode: 'scholar' | 'gentle' | 'strict';
};
export type Program = {
  id: string;
  schoolName: string;
  programName: string;
  major: string;
  region: string;
  year: number;
  difficulty: 'easy' | 'medium' | 'hard';
  scoreLine: number | null;
  enrollment: number | null;
  admissionRatio: number | null;
  sources: Source[];
  snapshotId: string;
};
export type ProgramFacts = {
  program: Program;
  metrics: {
    type: 'scoreLine' | 'enrollment' | 'admissionRatio';
    year: number;
    value: number | null;
    unit: 'points' | 'persons' | 'ratio';
    sources: Source[];
  }[];
  missingFields: string[];
  analysis?: ProgramRecommendation;
};
export type RecommendationInput = {
  undergraduateMajor: string;
  regions?: string[];
  year: number;
  estimatedScore?: number;
  difficulty: 'easy' | 'medium' | 'hard';
  targetMajor?: string;
  studyMode?: '全日制' | '非全日制';
  mathExam?: 'any' | 'math1' | 'math2' | 'math3';
  scoreScale?: 300 | 500;
  page?: number;
  pageSize?: number;
};
export type ProgramRecommendation = {
  program: Program;
  matchScore: number | null;
  reasons: string[];
  risks: string[];
  tier: 'reach' | 'match' | 'safety' | 'highRisk' | 'pending';
  studyMode: string | null;
  referenceScore: number | null;
  scoreGap: number | null;
  scoreHistory: RecommendationScoreSample[];
  examSubjects?: string | null;
  degreeType?: string | null;
  scoreScale?: (300 | 500) | null;
  scoreVolatility?: number | null;
  scoreChange?: number | null;
  enrollmentChange?: number | null;
  enrollmentBasis?: string | null;
  dataQuality?: 'sufficient' | 'limited';
  factors?: RecommendationFactor[];
  missingFields?: string[];
};
export type ProgramComparison = { year: number; programs: ProgramFacts[] };
export type SchoolEvaluation = {
  kind: 'schoolEvaluation';
  id: string;
  programId: string;
  status: 'completed' | 'insufficient_data';
  probability: number | null;
  reason: string;
  missingFields: string[];
  risks: string[];
  sources: Source[];
  modelVersion: string;
  calibrationVersion: string | null;
  snapshotId: string;
  createdAt: string;
};
export type Subject = {
  id: string;
  name: string;
  discipline:
    | 'computer'
    | 'electronicInformation'
    | 'education'
    | 'educationMaster'
    | 'economics'
    | 'finance'
    | 'appliedStatistics'
    | 'taxation'
    | 'internationalBusiness'
    | 'insurance'
    | 'assetValuation'
    | 'managementJoint'
    | 'management'
    | 'statistics'
    | 'law'
    | 'politicalScience'
    | 'marxism'
    | 'sociology'
    | 'publicSecurity'
    | 'psychology'
    | 'sport'
    | 'internationalChinese'
    | 'chinese'
    | 'foreignLanguages'
    | 'journalism'
    | 'historyStudies'
    | 'archaeology'
    | 'arts'
    | 'philosophy'
    | 'mathematics'
    | 'physics'
    | 'chemistry'
    | 'geographyEarth'
    | 'lifeScience'
    | 'biomedicalEngineering'
    | 'mechanicsMechanical'
    | 'energyElectrical'
    | 'materialsChemical'
    | 'textileLight'
    | 'civilArchitecture'
    | 'transport'
    | 'surveying'
    | 'environment'
    | 'resources'
    | 'safety'
    | 'food'
    | 'aerospaceDefense'
    | 'agronomy'
    | 'animalVeterinary'
    | 'forestry'
    | 'agricultureMaster'
    | 'military'
    | 'clinicalMedicine'
    | 'basicMedicine'
    | 'tcm'
    | 'stomatology'
    | 'publicHealth'
    | 'pharmacy'
    | 'chinesePharmacy'
    | 'nursing'
    | 'medicalTechnology';
  programId?: string;
  year?: number;
  bookIds: string[];
  books?: { id: string; title: string; edition: string }[];
  scope?: 'discipline';
  curriculumVersion?: string;
  order?: number;
};
export type ExamPoint = {
  knowledgeId: string;
  title: string;
  type: 'highFrequency' | 'errorProne' | 'memorize';
  content: string;
  sources: Source[];
};
export type Prediction = {
  kind: 'prediction';
  subjectId: string;
  targetYear: number;
  points: { knowledgeId: string; reason: string; frequency: number; confidence: number }[];
  disclaimer: string;
  sources: Source[];
  modelVersion: string;
};
export type Recognition = {
  kind: 'recognition';
  id: string;
  fileId: string;
  subjectId: string;
  text: string;
  confidence: number;
  requiresConfirmation: true;
  createdAt: string;
};
export type Conversation = {
  id: string;
  subjectId: string;
  contextVersion: number;
  createdAt: string;
  updatedAt: string;
};
export type QaMessageInput =
  | { subjectId?: string; text: string; requestId: string; contextVersion: number }
  | {
      subjectId?: string;
      recognitionId: string;
      confirmedText: string;
      requestId: string;
      contextVersion: number;
    };
export type QaGuidance = {
  steps: string[];
  hints: string[];
  method: string;
  sources: Source[];
  modelVersion: string;
};
export type QaMessage = {
  id: string;
  conversationId: string;
  role: 'user' | 'assistant';
  inputText: string;
  status: 'queued' | 'running' | 'completed' | 'failed_retryable' | 'failed' | 'cancelled';
  guidance: QaGuidance | null;
  contextVersion: number;
  version: number;
  createdAt: string;
};
export type QaResult = { kind: 'qa'; message: QaMessage };
export type PracticeSession = {
  id: string;
  type: 'daily' | 'weekly' | 'special' | 'professional';
  subjectId: string;
  knowledgeId: string | null;
  difficulty: 'easy' | 'medium' | 'hard';
  questions: Question[];
  createdAt: string;
  recommendationId?: string | null;
};
export type PracticeAttempt = {
  id: string;
  sessionId: string;
  questionVersionId: string;
  answer: Answer;
  correct: boolean;
  score: number;
  maxScore: number;
  correctAnswer: Answer;
  explanation: Explanation;
  wrongItemId: string | null;
  createdAt: string;
  durationMs?: number | null;
  changed?: boolean | null;
  knowledgeId?: string | null;
  subjectId?: string | null;
  knowledgeVersion?: number | null;
  difficultyGrade?: ('easy' | 'medium' | 'hard') | null;
  seq?: number | null;
  attemptNo?: number | null;
  submittedAt?: string | null;
  recommendationId?: string | null;
  questionId?: string;
  questionKind?: string;
  questionDifficulty?: string;
  viewedExplanation?: boolean;
  independent?: boolean;
  origin?: string;
};
export type WrongItem = {
  id: string;
  question: Question;
  attemptCount: number;
  lastAttemptAt: string;
  mastered: boolean;
  knowledgeId: string;
  version: number;
  subjectId: string;
  source: 'required' | 'professional';
  courseName: string;
  status: 'pending' | 'mastered';
  removed: boolean;
  removedAt?: string | null;
};
export type KnowledgeProgress = {
  subjectId: string;
  timeRange: 'week' | 'month' | 'all';
  items: {
    knowledgeId: string;
    attemptCount: number;
    correctCount: number;
    mastery: number | null;
  }[];
  algorithmVersion: string;
};
export type PlanTask = {
  id: string;
  subjectId: string;
  knowledgeId: string | null;
  scheduledDate: string;
  minutes: number;
  content: string;
  status: 'pending' | 'completed' | 'overdue';
  completedAt: string | null;
  version: number;
};
export type Plan = {
  id: string;
  status: 'draft' | 'active' | 'superseded';
  targetDate: string;
  dailyMinutes: number;
  profileVersion: number;
  tasks: PlanTask[];
  view: 'day' | 'week' | 'month';
  viewDate: string;
  version: number;
  createdAt: string;
  startDate?: string;
  studyDays?: number[];
  subjects?: PlanSubject[];
};
export type PlanGenerated = {
  kind: 'plan';
  plan: Plan;
  reason: string;
  sources: Source[];
  modelVersion: string;
};
export type PlanProgress = {
  planId: string;
  timeRange: 'week' | 'month' | 'all';
  plannedMinutes: number;
  completedMinutes: number;
  plannedTasks: number;
  completedTasks: number;
  completionRate: number | null;
  version: number;
};
export type Paper = {
  id: string;
  versionId: string;
  title: string;
  subject: 'politics' | 'english' | 'math';
  examType: string;
  year: number;
  durationMinutes: number;
  maxScore: number;
  questionCount: number;
  sources: Source[];
};
export type SavedAnswer = {
  questionId: string;
  answer: Answer | null;
  version: number;
  savedAt: string | null;
  knowledgeId?: string | null;
  subjectId?: string | null;
  knowledgeVersion?: number | null;
  difficultyGrade?: ('easy' | 'medium' | 'hard') | null;
  questionVersionId?: string | null;
  status?: ('answered' | 'skipped' | 'unanswered') | null;
  correct?: boolean | null;
  score?: number | null;
  maxScore?: number | null;
  durationMs?: number | null;
};
export type ExamSession = {
  id: string;
  paperVersionId: string;
  status: 'in_progress' | 'submitted';
  startedAt: string;
  deadlineAt: string;
  serverTime: string;
  questions: Question[];
  answers: SavedAnswer[];
  version: number;
  submittedAt?: string | null;
};
export type Submission = {
  submissionId: string;
  sessionId: string;
  jobId: string;
  status: 'queued' | 'running' | 'completed' | 'failed_retryable' | 'failed';
  scoringStatus: 'queued' | 'running' | 'completed' | 'failed_retryable' | 'failed';
  submittedAt: string;
  serverTime: string;
  resultUrl: string;
};
export type ScoreDimension = { name: string; score: number; maxScore: number; feedback: string };
export type ExamResult = {
  kind: 'examScore';
  sessionId: string;
  paperVersionId: string;
  scoringStatus: 'queued' | 'running' | 'completed' | 'failed_retryable' | 'failed';
  objectiveScore: number | null;
  subjectiveEstimate: number | null;
  totalScore: number | null;
  maxScore: number;
  dimensions: ExamScoreDimension[];
  weakSubjectIds: string[];
  rubricVersion: string;
  modelVersion: string | null;
  scoreSnapshotId: string | null;
  version: number;
  scoredAt?: string | null;
};
export type ExamAttempt = {
  sessionId: string;
  startedAt: string;
  submittedAt: string;
  scoringStatus: 'queued' | 'running' | 'completed' | 'failed_retryable' | 'failed';
  objectiveScore: number | null;
  subjectiveEstimate: number | null;
  totalScore: number | null;
  maxScore: number;
  answeredCount: number;
  questionCount: number;
  scoredAt: string | null;
};
export type RankingEntry = {
  rank: number;
  anonymousName: string;
  score: number;
  submittedAt: string;
};
export type Ranking = {
  paperVersionId: string;
  sampleCount: number;
  myRank: number | null;
  items: RankingEntry[];
  page: number;
  pageSize: number;
  total: number;
};
export type ScoreEstimate = {
  kind: 'scoreEstimate';
  estimatedScore: number;
  lowerBound: number;
  upperBound: number;
  strategy: string[];
  scoreSnapshotIds: string[];
  methodVersion: string;
  sources: Source[];
  modelVersion: string;
};
export type InterviewQuestion = { id: string; text: string; audioFileId: string | null };
export type Interview = {
  id: string;
  programId: string;
  mode: 'professional' | 'english' | 'pressure';
  language: 'zh-CN' | 'en-US';
  duration: number;
  status: 'in_progress' | 'finished';
  firstQuestion: InterviewQuestion;
  version: number;
  createdAt: string;
};
export type InterviewTurnInput =
  { text: string; requestId: string } | { audioFileId: string; requestId: string };
export type InterviewTurn = {
  kind: 'interviewTurn';
  id: string;
  interviewId: string;
  transcript: string;
  followup: InterviewQuestion;
  dimensions: ScoreDimension[];
  suggestions: string[];
  modelVersion: string;
};
export type InterviewReport = {
  kind: 'interviewReport';
  interviewId: string;
  status: 'queued' | 'running' | 'completed' | 'failed_retryable' | 'failed';
  turns: InterviewTurn[];
  dimensions: ScoreDimension[];
  summary: string | null;
  englishSuggestions: string[];
  rubricVersion: string;
  version: number;
};
export type IntroductionReview = {
  kind: 'introductionReview';
  original: string;
  revised: string;
  language: 'zh-CN' | 'en-US';
  dimensions: ScoreDimension[];
  suggestions: string[];
  modelVersion: string;
};
export type InterviewGuidance = {
  type: 'etiquette' | 'process';
  programId: string;
  title: string;
  content: string;
  sources: Source[];
};
export type StudyEvent = {
  eventId: string;
  type: 'reading' | 'practice' | 'qa' | 'mockExam' | 'interview';
  startAt: string;
  endAt: string;
  taskId: string | null;
  focusSelfReport: number | null;
};
export type StudyEventSaved = {
  id: string;
  event: StudyEvent;
  effectiveMinutes: number;
  createdAt: string;
};
export type Dashboard = {
  from: string;
  to: string;
  timezone: 'Asia/Shanghai';
  studyMinutes: number;
  focus: number | null;
  correctRate: number | null;
  attemptCount: number;
  curve: { date: string; studyMinutes: number; correctRate: number | null; attemptCount: number }[];
  algorithmVersion: string;
};
export type WeaknessRadar = {
  subjectId: string;
  from: string;
  to: string;
  items: { knowledgeId: string; name: string; mastery: number | null; sampleCount: number }[];
  algorithmVersion: string;
};
export type WeeklyReport = {
  weekStart: string;
  timezone: 'Asia/Shanghai';
  status: 'pending' | 'completed' | 'failed_retryable';
  studyMinutes: number;
  correctRate: number | null;
  summary: string | null;
  suggestions: string[];
  algorithmVersion: string;
  generatedAt: string | null;
};
export type Notice = {
  id: string;
  title: string;
  content: string;
  programId: string | null;
  region: string | null;
  year: number;
  category:
    'policy' | 'schoolNotice' | 'registration' | 'confirmation' | 'admissionTicket' | 'exam';
  publishedAt: string;
  sources: Source[];
  version: number;
};
export type NoticeChanges = {
  noticeId: string;
  fromVersion: number;
  toVersion: number;
  changes: {
    field: 'title' | 'content' | 'publishedAt' | 'sources';
    before: string | null;
    after: string | null;
  }[];
  sources: Source[];
};
export type NewsFollows = {
  programIds: string[];
  region: string | null;
  year: number;
  version: number;
};
export type Milestone = {
  id: string;
  type: 'registration' | 'confirmation' | 'admissionTicket' | 'exam';
  year: number;
  region: string | null;
  programId: string | null;
  startsAt: string | null;
  endsAt: string | null;
  verified: boolean;
  sources: Source[];
  version: number;
};
export type Notification = {
  id: string;
  eventId: string;
  type: 'policy.updated' | 'task.reminder' | 'exam.scored' | 'teaching.task.assigned';
  title: string;
  content: string;
  resourceId: string;
  read: boolean;
  readAt: string | null;
  createdAt: string;
  version: number;
};
export type FieldError = { field: string; reason: string };
export type JobError = {
  code: 'DEPENDENCY_UNAVAILABLE' | 'PROVIDER_TIMEOUT' | 'VALIDATION_FAILED' | 'INTERNAL_ERROR';
  message: string;
  retryable: boolean;
};
export type JobResult =
  | AvatarInteraction
  | SchoolEvaluation
  | Explanation
  | StudyFeedback
  | Prediction
  | Recognition
  | QaResult
  | PlanGenerated
  | ExamResult
  | ScoreEstimate
  | InterviewTurn
  | InterviewReport
  | IntroductionReview;
export type Job = {
  id: string;
  kind:
    | 'avatarInteraction'
    | 'schoolEvaluation'
    | 'explanation'
    | 'studyFeedback'
    | 'prediction'
    | 'recognition'
    | 'qa'
    | 'plan'
    | 'examScore'
    | 'scoreEstimate'
    | 'interviewTurn'
    | 'interviewReport'
    | 'introductionReview';
  status: 'queued' | 'running' | 'completed' | 'failed_retryable' | 'failed' | 'cancelled';
  version: number;
  progress: number;
  resourceId: string | null;
  resultUrl: string;
  result: JobResult | null;
  error: JobError | null;
  createdAt: string;
  updatedAt: string;
};
export type Accepted = {
  jobId: string;
  status: 'queued';
  resultUrl: string;
  resourceId: string | null;
};
export type MessageAccepted = {
  jobId: string;
  messageId: string;
  status: 'queued';
  resultUrl: string;
  contextVersion: number;
};
export type EventAiDelta = {
  eventId: string;
  type: 'ai.delta';
  resourceId: string;
  version: number;
  occurredAt: string;
  data: { jobId: string; messageId: string | null; sequence: number; text: string };
};
export type EventAiCompleted = {
  eventId: string;
  type: 'ai.completed';
  resourceId: string;
  version: number;
  occurredAt: string;
  data: { jobId: string; messageId: string | null; resultUrl: string };
};
export type EventJobFailed = {
  eventId: string;
  type: 'job.failed';
  resourceId: string;
  version: number;
  occurredAt: string;
  data: { jobId: string; error: JobError };
};
export type EventTaskReminder = {
  eventId: string;
  type: 'task.reminder';
  resourceId: string;
  version: number;
  occurredAt: string;
  data: { planId: string; taskId: string; scheduledDate: string; message: string };
};
export type EventExamScored = {
  eventId: string;
  type: 'exam.scored';
  resourceId: string;
  version: number;
  occurredAt: string;
  data: { sessionId: string; scoreSnapshotId: string; resultUrl: string };
};
export type EventPolicyUpdated = {
  eventId: string;
  type: 'policy.updated';
  resourceId: string;
  version: number;
  occurredAt: string;
  data: { noticeId: string; notificationId: string; noticeVersion: number };
};
export type EventPayload =
  | EventAiDelta
  | EventAiCompleted
  | EventJobFailed
  | EventTaskReminder
  | EventExamScored
  | EventPolicyUpdated
  | EventTeachingTaskAssigned;
export type Error400 = {
  code: 'INVALID_REQUEST';
  message: string;
  data: null;
  traceId: string;
  details: FieldError[];
};
export type Error401 = {
  code: 'UNAUTHENTICATED' | 'INVALID_CREDENTIALS';
  message: string;
  data: null;
  traceId: string;
  details: FieldError[];
};
export type Error403 = {
  code: 'FORBIDDEN' | 'CSRF_REJECTED' | 'ROLE_NOT_ASSIGNED';
  message: string;
  data: null;
  traceId: string;
  details: FieldError[];
};
export type Error404 = {
  code: 'RESOURCE_NOT_FOUND';
  message: string;
  data: null;
  traceId: string;
  details: FieldError[];
};
export type Error409 = {
  code:
    | 'VERSION_CONFLICT'
    | 'INVALID_STATE'
    | 'IDEMPOTENCY_MISMATCH'
    | 'PLAN_NOT_DRAFT'
    | 'EXAM_CLOSED'
    | 'ACCOUNT_EXISTS';
  message: string;
  data: null;
  traceId: string;
  details: FieldError[];
};
export type Error422 = {
  code: 'VALIDATION_FAILED' | 'INSUFFICIENT_INPUT';
  message: string;
  data: null;
  traceId: string;
  details: FieldError[];
};
export type Error429 = {
  code: 'RATE_LIMITED';
  message: string;
  data: null;
  traceId: string;
  details: FieldError[];
};
export type Error500 = {
  code: 'INTERNAL_ERROR';
  message: string;
  data: null;
  traceId: string;
  details: FieldError[];
};
export type Error503 = {
  code: 'DEPENDENCY_UNAVAILABLE';
  message: string;
  data: null;
  traceId: string;
  details: FieldError[];
};
export type Error504 = {
  code: 'PROVIDER_TIMEOUT';
  message: string;
  data: null;
  traceId: string;
  details: FieldError[];
};
export type Response001 = { code: 'OK'; message: string; data: Csrf; traceId: string };
export type Response002 = { code: 'OK'; message: string; data: CurrentUser; traceId: string };
export type Response004 = { code: 'OK'; message: string; data: Profile; traceId: string };
export type Response005 = { code: 'OK'; message: string; data: Profile; traceId: string };
export type Response006 = { code: 'OK'; message: string; data: File; traceId: string };
export type Response007 = { code: 'OK'; message: string; data: File; traceId: string };
export type Response009 = { code: 'OK'; message: string; data: Job; traceId: string };
export type Response010 = { code: 'OK'; message: string; data: EventPayload; traceId: string };
export type AvatarAssets = { items: AvatarAsset[] };
export type Response011 = { code: 'OK'; message: string; data: AvatarAssets; traceId: string };
export type Response012 = { code: 'OK'; message: string; data: AvatarPreferences; traceId: string };
export type Response013 = { code: 'OK'; message: string; data: AvatarPreferences; traceId: string };
export type Response014 = { code: 'OK'; message: string; data: Accepted; traceId: string };
export type CheckinInput = { localDate: string };
export type Response015 = { code: 'OK'; message: string; data: Checkin; traceId: string };
export type Response016 = { code: 'OK'; message: string; data: Supervision; traceId: string };
export type Response017 = {
  code: 'OK';
  message: string;
  data: ReminderPreferences;
  traceId: string;
};
export type Response018 = {
  code: 'OK';
  message: string;
  data: ReminderPreferences;
  traceId: string;
};
export type ProgramPage = {
  items: Program[];
  page: number;
  pageSize: number;
  total: number;
  hasMore?: boolean;
  nextCursor?: string | null;
};
export type Response019 = { code: 'OK'; message: string; data: ProgramPage; traceId: string };
export type ProgramRecommendations = {
  items: ProgramRecommendation[];
  page?: number;
  pageSize?: number;
  total?: number;
  year?: number;
  message?: string;
  tierCounts?: { reach: number; match: number; safety: number; highRisk: number; pending: number };
};
export type Response020 = {
  code: 'OK';
  message: string;
  data: ProgramRecommendations;
  traceId: string;
};
export type Response021 = { code: 'OK'; message: string; data: ProgramFacts; traceId: string };
export type ComparisonInput = {
  programIds: string[];
  year: number;
  undergraduateMajor?: string;
  estimatedScore?: number;
  difficulty?: 'easy' | 'medium' | 'hard';
  scoreScale?: 300 | 500;
};
export type Response022 = { code: 'OK'; message: string; data: ProgramComparison; traceId: string };
export type EvaluationInput = { programId: string; estimatedScore: number; profileVersion: number };
export type Response023 = { code: 'OK'; message: string; data: Accepted; traceId: string };
export type Response024 = { code: 'OK'; message: string; data: SchoolEvaluation; traceId: string };
export type Response025 = { code: 'OK'; message: string; data: KnowledgeTree; traceId: string };
export type PublicExplanationInput = {
  knowledgeId: string;
  level: 'basic' | 'standard' | 'advanced';
  version: number;
};
export type Response026 = { code: 'OK'; message: string; data: Accepted; traceId: string };
export type ExamPoints = { items: ExamPoint[] };
export type Response027 = { code: 'OK'; message: string; data: ExamPoints; traceId: string };
export type EnglishTaskInput = { type: 'vocabulary' | 'sentence' | 'composition'; content: string };
export type Response028 = { code: 'OK'; message: string; data: Accepted; traceId: string };
export type PoliticsTaskInput = {
  type: 'syllabus' | 'prediction' | 'recitation' | 'currentAffairs';
  year: number;
  content?: string;
};
export type Response029 = { code: 'OK'; message: string; data: Accepted; traceId: string };
export type MathTaskInput = { type: 'derivation' | 'classification' | 'guidance'; content: string };
export type Response030 = { code: 'OK'; message: string; data: Accepted; traceId: string };
export type Subjects = { items: Subject[] };
export type Response031 = { code: 'OK'; message: string; data: Subjects; traceId: string };
export type Response032 = { code: 'OK'; message: string; data: KnowledgeTree; traceId: string };
export type BookExplanationInput = {
  bookId: string;
  edition: string;
  chapterId: string;
  question: string;
};
export type Response033 = { code: 'OK'; message: string; data: Accepted; traceId: string };
export type PastQuestionPage = { items: Question[]; page: number; pageSize: number; total: number };
export type Response034 = { code: 'OK'; message: string; data: PastQuestionPage; traceId: string };
export type ProfessionalExplanationInput = {
  questionVersionId: string;
  level: 'basic' | 'standard' | 'advanced';
};
export type Response035 = { code: 'OK'; message: string; data: Accepted; traceId: string };
export type PredictionInput = {
  subjectId: string;
  targetYear: number;
  historyRange: { fromYear: number; toYear: number };
};
export type Response036 = { code: 'OK'; message: string; data: Accepted; traceId: string };
export type ConversationInput = { subjectId?: string };
export type Response037 = { code: 'OK'; message: string; data: Conversation; traceId: string };
export type RecognitionInput = { fileId: string; subjectId?: string };
export type Response038 = { code: 'OK'; message: string; data: Accepted; traceId: string };
export type Response039 = { code: 'OK'; message: string; data: MessageAccepted; traceId: string };
export type MessagePage = { items: QaMessage[]; page: number; pageSize: number; total: number };
export type Response040 = { code: 'OK'; message: string; data: MessagePage; traceId: string };
export type Response041 = { code: 'OK'; message: string; data: QaMessage; traceId: string };
export type CancelMessageInput = { version: number };
export type Response042 = { code: 'OK'; message: string; data: QaMessage; traceId: string };
export type PracticeSessionInput = {
  type: 'daily' | 'weekly' | 'special' | 'professional';
  subjectId: string;
  knowledgeId: string | null;
  difficulty: 'easy' | 'medium' | 'hard';
  questionId?: string;
};
export type Response043 = { code: 'OK'; message: string; data: PracticeSession; traceId: string };
export type Response044 = { code: 'OK'; message: string; data: PracticeSession; traceId: string };
export type PracticeAttemptInput = {
  questionVersionId: string;
  answer: Answer;
  requestId: string;
  durationMs?: number | null;
  changed?: boolean | null;
  attemptId?: string;
  recommendationId?: string | null;
  viewedExplanation?: boolean;
};
export type Response045 = { code: 'OK'; message: string; data: PracticeAttempt; traceId: string };
export type WrongItemPage = { items: WrongItem[]; page: number; pageSize: number; total: number };
export type Response046 = { code: 'OK'; message: string; data: WrongItemPage; traceId: string };
export type AttemptPage = {
  items: PracticeAttempt[];
  page: number;
  pageSize: number;
  total: number;
};
export type Response047 = { code: 'OK'; message: string; data: AttemptPage; traceId: string };
export type SimilarQuestions = { items: Question[] };
export type Response048 = { code: 'OK'; message: string; data: SimilarQuestions; traceId: string };
export type Response049 = { code: 'OK'; message: string; data: KnowledgeProgress; traceId: string };
export type PlanInput = {
  profileVersion: number;
  targetDate: string;
  dailyMinutes: number;
  baseline: Baseline[];
  studyDays?: number[];
  subjectWeights?: SubjectWeight[];
};
export type Response050 = { code: 'OK'; message: string; data: Accepted; traceId: string };
export type Response051 = { code: 'OK'; message: string; data: Plan; traceId: string };
export type PlanTaskPatch = {
  scheduledDate?: string;
  minutes?: number;
  content?: string;
  version: number;
};
export type Response052 = { code: 'OK'; message: string; data: PlanTask; traceId: string };
export type PlanConfirmInput = { version: number };
export type Response053 = { code: 'OK'; message: string; data: Plan; traceId: string };
export type PlanAdjustmentInput = { reason: string; timeBudget: number; progressVersion: number };
export type Response054 = { code: 'OK'; message: string; data: Accepted; traceId: string };
export type CompleteTaskInput = { version: number; eventId: string };
export type Response055 = { code: 'OK'; message: string; data: PlanTask; traceId: string };
export type Response056 = { code: 'OK'; message: string; data: PlanProgress; traceId: string };
export type PaperPage = {
  items: Paper[];
  page: number;
  pageSize: number;
  total: number;
  activeSessions?: ActiveExamSession[];
};
export type ExamAttemptPage = {
  paper: Paper;
  items: ExamAttempt[];
  page: number;
  pageSize: number;
  total: number;
};
export type Response057 = { code: 'OK'; message: string; data: PaperPage; traceId: string };
export type ExamStartInput = { paperVersionId: string; requestId: string };
export type Response058 = { code: 'OK'; message: string; data: ExamSession; traceId: string };
export type Response059 = { code: 'OK'; message: string; data: ExamSession; traceId: string };
export type ExamAnswerInput = {
  answer: Answer | null;
  version: number;
  requestId: string;
  durationMs?: number | null;
  status?: ('answered' | 'skipped') | null;
};
export type Response060 = { code: 'OK'; message: string; data: SavedAnswer; traceId: string };
export type ExamSubmitInput = { version: number };
export type Response061 = { code: 'OK'; message: string; data: Submission; traceId: string };
export type Response062 = { code: 'OK'; message: string; data: ExamResult; traceId: string };
export type Response063 = { code: 'OK'; message: string; data: Ranking; traceId: string };
export type Response148 = { code: 'OK'; message: string; data: ExamAttemptPage; traceId: string };
export type ScoreEstimateInput = { scoreSnapshotIds: string[]; profileVersion: number };
export type Response064 = { code: 'OK'; message: string; data: Accepted; traceId: string };
export type InterviewInput = {
  programId: string;
  mode: 'professional' | 'english' | 'pressure';
  language: 'zh-CN' | 'en-US';
  duration: number;
  consent: true;
};
export type Response065 = { code: 'OK'; message: string; data: Interview; traceId: string };
export type Response066 = { code: 'OK'; message: string; data: Accepted; traceId: string };
export type InterviewFinishInput = { version: number };
export type Response067 = { code: 'OK'; message: string; data: Accepted; traceId: string };
export type Response068 = { code: 'OK'; message: string; data: InterviewReport; traceId: string };
export type IntroductionReviewInput = {
  content: string;
  language: 'zh-CN' | 'en-US';
  programId: string;
};
export type Response069 = { code: 'OK'; message: string; data: Accepted; traceId: string };
export type Response070 = { code: 'OK'; message: string; data: InterviewGuidance; traceId: string };
export type Response071 = { code: 'OK'; message: string; data: StudyEventSaved; traceId: string };
export type Response072 = { code: 'OK'; message: string; data: Dashboard; traceId: string };
export type Response073 = { code: 'OK'; message: string; data: WeaknessRadar; traceId: string };
export type Response074 = { code: 'OK'; message: string; data: WeeklyReport; traceId: string };
export type NoticePage = { items: Notice[]; page: number; pageSize: number; total: number };
export type Response075 = { code: 'OK'; message: string; data: NoticePage; traceId: string };
export type Response076 = { code: 'OK'; message: string; data: NoticeChanges; traceId: string };
export type Response077 = { code: 'OK'; message: string; data: NewsFollows; traceId: string };
export type Response078 = { code: 'OK'; message: string; data: NewsFollows; traceId: string };
export type Milestones = { items: Milestone[] };
export type Response079 = { code: 'OK'; message: string; data: Milestones; traceId: string };
export type NotificationPage = {
  items: Notification[];
  page: number;
  pageSize: number;
  total: number;
};
export type Response080 = { code: 'OK'; message: string; data: NotificationPage; traceId: string };
export type NotificationReadInput = { version: number };
export type Response081 = { code: 'OK'; message: string; data: Notification; traceId: string };
export type AuthLoginInput = { email: string; password: string };
export type AuthRegisterInput = {
  email: string;
  code: string;
  password: string;
  confirmPassword: string;
  displayName: string;
  acceptedTerms: true;
};
export type ChatAttachmentInput = { file: string };
export type ChatAttachmentCreated = { id: string };
export type AuthUserResponse = { code: 'OK'; message: string; data: AuthIdentity; traceId: string };
export type ChatAttachmentResponse = {
  code: 'OK';
  message: string;
  data: ChatAttachmentCreated;
  traceId: string;
};
export type AuthIdentity = {
  id: string;
  email: string;
  displayName: string;
  activeRole: 'STUDENT' | 'TEACHER' | 'ADMIN';
  roles: ('STUDENT' | 'TEACHER' | 'ADMIN')[];
  permissions: string[];
};
export type TeachingTask = {
  id: string;
  teacherId: string;
  studentId: string;
  title: string;
  description: string;
  assignment?: string | null;
  attachments?: TeachingTaskAttachment[];
  deadline: string;
  status: 'pending' | 'completed' | 'cancelled' | 'submitted' | 'graded';
  version: number;
  createdAt: string;
  completedAt: string | null;
  classId?: string | null;
  requiresSubmission?: boolean;
  submission?: TeachingSubmission | null;
  publicationId?: string;
};
export type TeacherStudent = { id: string; displayName: string; loginName: string };
export type TeachingTeacher = { id: string; displayName: string; connected: boolean };
export type TeacherStudentList = { items: TeacherStudent[] };
export type TeachingTeacherList = { items: TeachingTeacher[] };
export type TeachingTaskList = { items: TeachingTask[] };
export type TeacherConnection = { teacherId: string; connected: boolean };
export type TeacherStudentSummary = {
  studentId: string;
  statistics: Dashboard;
  planTaskCount: number;
  completedPlanTaskCount: number;
  examScores: { id: string; totalScore: number | null }[];
};
export type TeachingTaskInput = {
  studentId: string;
  title: string;
  description: string;
  assignment?: string | null;
  attachments?: TeachingTaskAttachmentInput[];
  deadline: string;
  requiresSubmission?: boolean;
};
export type TeachingVersionInput = { version: number };
export type op087Response = {
  code: 'OK';
  message: string;
  data: TeacherStudentList;
  traceId: string;
};
export type op088Response = {
  code: 'OK';
  message: string;
  data: TeacherStudentSummary;
  traceId: string;
};
export type op089Response = {
  code: 'OK';
  message: string;
  data: TeachingTaskList;
  traceId: string;
};
export type op090Response = { code: 'OK'; message: string; data: TeachingTask; traceId: string };
export type op091Response = { code: 'OK'; message: string; data: TeachingTask; traceId: string };
export type op092Response = {
  code: 'OK';
  message: string;
  data: TeachingTeacherList;
  traceId: string;
};
export type op093Response = {
  code: 'OK';
  message: string;
  data: TeacherConnection;
  traceId: string;
};
export type op094Response = {
  code: 'OK';
  message: string;
  data: TeacherConnection;
  traceId: string;
};
export type op095Response = {
  code: 'OK';
  message: string;
  data: TeachingTaskList;
  traceId: string;
};
export type op096Response = { code: 'OK'; message: string; data: TeachingTask; traceId: string };
export type StudyMode = 'SCHOLAR' | 'GENTLE' | 'STRICT';
export type StudyModeSetting = { mode: StudyMode };
export type StudySupervisionTask = {
  id: string;
  title: string;
  scheduledAt: string | null;
  started: boolean;
};
export type StudyFocusTimer = {
  id: string;
  title: string;
  focusStart: string | null;
  focusEnd: string | null;
};
export type StudyReminderAction = 'START_RECOMMENDED' | 'START_FIVE' | 'START_TIMER';
export type StudyReminderCard = {
  taskId: string;
  sourceTaskId: string;
  title: string;
  scheduledAt: string;
  scheduledLabel: string;
  round: number;
  action: StudyReminderAction;
  text: string;
  priority: number | null;
  minutes: number | null;
};
export type StudyCompletionFeedback = { id: string; text: string };
export type StudySupervisionState = {
  mode: StudyMode;
  date: string;
  tasks: StudySupervisionTask[];
  reminders: StudyReminderCard[];
  timers: StudyFocusTimer[];
  feedback: StudyCompletionFeedback | null;
};
export type StudySupervisionTaskAction =
  | { action: 'START' | 'CONTINUE' | 'STOP' | 'COMPLETE' }
  | { action: 'SCHEDULE'; scheduledAt: string }
  | { action: 'DISMISS'; scheduledAt: string; round: number };
export type StudySupervisionTaskResult = { ok: true };
export type Response97 = { code: 'OK'; message: string; data: StudyModeSetting; traceId: string };
export type Response98 = { code: 'OK'; message: string; data: StudyModeSetting; traceId: string };
export type Response99 = {
  code: 'OK';
  message: string;
  data: StudySupervisionState;
  traceId: string;
};
export type Response100 = {
  code: 'OK';
  message: string;
  data: StudySupervisionTaskResult;
  traceId: string;
};
export type TeachingSubmission = {
  taskId: string;
  content: string;
  submittedAt: string;
  score: number | null;
  feedback: string | null;
  gradedAt: string | null;
  attachment?: TeachingAttachment | null;
};
export type TeachingClassTaskInput = {
  title: string;
  description: string;
  assignment?: string | null;
  attachments?: TeachingTaskAttachmentInput[];
  deadline: string;
  requiresSubmission?: boolean;
};
export type TeachingClass = {
  id: string;
  name: string;
  code: string;
  teacherName: string;
  memberCount: number;
};
export type TeachingClassList = { items: TeachingClass[] };
export type TeachingClassInput = { name: string; code: string };
export type TeachingClassJoinInput = { code: string };
export type TeachingClassReference = { id: string };
export type TeachingClassPublishResult = { assignedCount: number };
export type TeachingSubmissionInput = { version: number; content: string };
export type TeachingGradeInput = { version: number; score: number; feedback: string };
export type op101Response = {
  code: 'OK';
  message: string;
  data: TeachingClassList;
  traceId: string;
};
export type op102Response = {
  code: 'OK';
  message: string;
  data: TeachingClassReference;
  traceId: string;
};
export type op103Response = {
  code: 'OK';
  message: string;
  data: TeachingClassList;
  traceId: string;
};
export type op104Response = {
  code: 'OK';
  message: string;
  data: TeachingClassReference;
  traceId: string;
};
export type op105Response = { code: 'OK'; message: string; data: TeachingTask; traceId: string };
export type op106Response = { code: 'OK'; message: string; data: TeachingTask; traceId: string };
export type op107Response = {
  code: 'OK';
  message: string;
  data: TeachingClassReference;
  traceId: string;
};
export type op108Response = {
  code: 'OK';
  message: string;
  data: TeachingClassPublishResult;
  traceId: string;
};
export type EventTeachingTaskAssigned = {
  eventId: string;
  type: 'teaching.task.assigned';
  resourceId: string;
  version: number;
  occurredAt: string;
  data: { taskId: string };
};
export type TeachingAttachment = { fileName: string; sizeBytes: number };
export type TeachingPublishClassTarget = { classId: string; studentIds?: string[] };
export type TeachingBatchInput = {
  title: string;
  description: string;
  assignment?: string | null;
  attachments?: TeachingTaskAttachmentInput[];
  deadline: string;
  requiresSubmission?: boolean;
  classes?: TeachingPublishClassTarget[];
  studentIds?: string[];
};
export type TeachingAttachmentSubmissionInput = {
  version: number;
  content?: string;
  file?: string;
  fileId?: string;
};
export type op109Response = {
  code: 'OK';
  message: string;
  data: TeacherStudentList;
  traceId: string;
};
export type op110Response = {
  code: 'OK';
  message: string;
  data: TeachingClassPublishResult;
  traceId: string;
};
export type op111Response = { code: 'OK'; message: string; data: TeachingTask; traceId: string };
export type Request114 = { workspace: 'STUDENT' | 'TEACHER' | 'ADMIN' };
export type Response114 = { code: 'OK'; message: string; traceId: string; data: AuthIdentity };
export type Request115 = {
  email?: string;
  purpose: 'REGISTER' | 'RESET' | 'ACTIVATE';
  token?: string;
};
export type Response115 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Request116 = { email: string; code: string; password: string; confirmPassword: string };
export type Request117 = { token: string };
export type Response117 = {
  code: 'OK';
  message: string;
  traceId: string;
  data: { email: string; legacy: boolean; bootstrap: boolean };
};
export type Request118 = {
  token: string;
  code: string;
  password: string;
  confirmPassword: string;
  legacyPassword?: string;
};
export type Request119 = { email: string; currentPassword: string };
export type Response119 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Request120 = { email: string; currentPassword: string; code: string };
export type Response121 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Response122 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Response123 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Request124 = { version: number; displayName: string; reason: string };
export type Response124 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Request125 = {
  version: number;
  roles: ('STUDENT' | 'TEACHER' | 'ADMIN')[];
  reason: string;
};
export type Response125 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Request126 = { version: number; reason: string };
export type Response126 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Request127 = { version: number; reason: string };
export type Response127 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Request128 = { version: number; reason: string };
export type Response128 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Request129 = { version: number; reason: string };
export type Response129 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Request130 = { email: string; displayName: string; reason: string };
export type Response130 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Request131 = { version: number; email: string; reason: string };
export type Response131 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Response132 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Response133 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Request134 = { version: number; name: string; reason: string };
export type Response134 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Request135 = { version: number; permissions: string[]; reason: string };
export type Response135 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Response136 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Response137 = { code: 'OK'; message: string; traceId: string; data: {} };
export type Request138 = { version: number; announcement: string; reason: string };
export type Response138 = { code: 'OK'; message: string; traceId: string; data: {} };
export type ExamScoreDimension = {
  name: string;
  score: number;
  maxScore: number;
  feedback: string;
  questionId?: string | null;
  questionVersionId?: string | null;
  correct?: boolean | null;
};
export type MasteryEstimate = {
  knowledgeId: string;
  sampleCount: number;
  mastery: number | null;
  confidence: number | null;
  stddev: number | null;
  weight: number | null;
  source: 'model' | 'blend' | 'bandit' | 'greedy' | 'rule';
  modelVersion: string;
  knowledgeName?: string;
};
export type RecommendationReason = {
  code: string;
  message: string;
  sampleCount?: number;
  correctCount?: number;
  prerequisiteId?: string;
  mastery?: number | null;
};
export type KnowledgeRecommendation = {
  questionVersionId: string;
  knowledgeId: string;
  confidence: number | null;
  stddev: number | null;
  weight: number | null;
  source: 'model' | 'blend' | 'bandit' | 'greedy' | 'rule';
  modelVersion: string;
  reason: RecommendationReason;
  questionId?: string;
  rank?: number;
  ucbScore?: number | null;
  knowledgeName?: string;
  questionStem?: string;
};
export type TrainingSequenceEvent = {
  userId: string;
  eventId: string;
  source: 'practice' | 'exam';
  sessionId: string;
  seq: number;
  questionVersionId: string;
  knowledgeId: string | null;
  subjectId: string | null;
  knowledgeVersion: number | null;
  difficultyGrade: ('easy' | 'medium' | 'hard') | null;
  status: 'answered' | 'skipped' | 'unanswered';
  correct: boolean | null;
  score: number | null;
  maxScore: number | null;
  scoreRatio: number | null;
  createdAt: string;
  scoredAt: string;
  durationMs: number | null;
  qualityFlags: string[];
  attemptNo?: number | null;
  changed?: boolean | null;
};
export type MasteryEstimates = {
  subjectId: string;
  asOf: string;
  items: KnowledgeMasteryDetail[];
  algorithmVersion?: string;
};
export type Response139 = { code: 'OK'; message: string; data: MasteryEstimates; traceId: string };
export type KnowledgeRecommendations = {
  subjectId: string;
  asOf: string;
  items: KnowledgeRecommendation[];
  algorithmVersion?: string;
};
export type Response140 = {
  code: 'OK';
  message: string;
  data: KnowledgeRecommendations;
  traceId: string;
};
export type TrainingSequencePage = {
  items: TrainingSequenceEvent[];
  page: number;
  pageSize: number;
  total: number;
  asOf: string;
  schemaVersion: 'training-sequence-v1';
};
export type Response141 = {
  code: 'OK';
  message: string;
  data: TrainingSequencePage;
  traceId: string;
};
export type RecommendationScoreSample = { year: number; scoreLine: number; sources: Source[] };
export type KnowledgeMasteryDetail = MasteryEstimate;
export type MsgPerson = { id: string; displayName: string };
export type MsgSearchPerson = { id: string; displayName: string; friend: boolean };
export type MsgFriendRequest = {
  id: string;
  senderId: string;
  recipientId: string;
  displayName: string;
  greeting: string;
  status: 'pending' | 'accepted' | 'rejected';
  updatedAt: string;
};
export type MsgChat = {
  id: number;
  senderId: string;
  recipientId: string;
  clientId: string;
  content: string;
  createdAt: string;
};
export type MsgConversation = {
  id: string;
  displayName: string;
  content: string;
  createdAt: string;
  lastId: number;
  unread: number;
};
export type MsgNotice = {
  id: number;
  actorId: string;
  actorName: string;
  taskId: string;
  kind: 'task.assigned' | 'task.submitted' | 'task.graded' | 'task.completed' | 'task.cancelled';
  title: string;
  content: string;
  createdAt: string;
  read: boolean;
};
export type MsgOverview = {
  unreadChats: number;
  unreadNotices: number;
  pendingRequests: number;
  revision: string;
};
export type MsgHistory = {
  items: MsgChat[];
  hasMore: boolean;
  friend: boolean;
  peerReadId: number;
};
export type MsgNoticePage = { items: MsgNotice[]; hasMore: boolean };
export type MsgApplyInput = { userId: string; greeting?: string };
export type MsgRespondInput = { accept: boolean };
export type MsgSendInput = { clientId: string; content: string };
export type MsgReadInput = { lastReadId: number };
export type Response_msg001 = { code: 'OK'; message: string; data: MsgOverview; traceId: string };
export type Response_msg002 = {
  code: 'OK';
  message: string;
  data: { items: MsgSearchPerson[] };
  traceId: string;
};
export type Response_msg003 = {
  code: 'OK';
  message: string;
  data: { items: MsgPerson[] };
  traceId: string;
};
export type Response_msg004 = {
  code: 'OK';
  message: string;
  data: { id: string };
  traceId: string;
};
export type Response_msg005 = {
  code: 'OK';
  message: string;
  data: { items: MsgFriendRequest[] };
  traceId: string;
};
export type Response_msg006 = {
  code: 'OK';
  message: string;
  data: { id: string };
  traceId: string;
};
export type Response_msg007 = {
  code: 'OK';
  message: string;
  data: { id: string };
  traceId: string;
};
export type Response_msg008 = {
  code: 'OK';
  message: string;
  data: { items: MsgConversation[] };
  traceId: string;
};
export type Response_msg009 = { code: 'OK'; message: string; data: MsgHistory; traceId: string };
export type Response_msg010 = { code: 'OK'; message: string; data: MsgChat; traceId: string };
export type Response_msg011 = {
  code: 'OK';
  message: string;
  data: { lastReadId: number };
  traceId: string;
};
export type Response_msg012 = { code: 'OK'; message: string; data: MsgNoticePage; traceId: string };
export type Response_msg013 = {
  code: 'OK';
  message: string;
  data: { id: number };
  traceId: string;
};
export type Response_msg014 = {
  code: 'OK';
  message: string;
  data: { read: boolean };
  traceId: string;
};
export type RecommendationFactor = { name: string; score: number | null; weight: number };
export type SchoolOptions = {
  years: number[];
  selectedYear: number | null;
  regions: string[];
  majors: string[];
  schools: string[];
  total: number;
};
export type ResponseSchoolOptions = {
  code: 'OK';
  message: string;
  data: SchoolOptions;
  traceId: string;
};
export type Response142 = { code: 'OK'; message: string; data: WrongItem; traceId: string };
export type Response143 = { code: 'OK'; message: string; data: PracticeSession; traceId: string };
export type TeachingTaskAttachmentInput = {
  fileName: string;
  contentType: string;
  data?: string;
  fileId?: string;
};
export type TeachingTaskAttachment = {
  id: string;
  fileName: string;
  contentType: string;
  sizeBytes: number;
};
export type BehaviorEventInput = {
  eventId: string;
  name: string;
  page: string;
  module?: string;
  occurredAt: string;
  props?: {};
  itemId?: string;
  itemType?: string;
  source?: string;
  recommendationId?: string;
  attemptId?: string;
  subjectId?: string;
  knowledgeId?: string;
  kind?: string;
  difficulty?: string;
};
export type BehaviorEventBatch = {
  sessionId: string;
  appVersion: string;
  sentAt?: string;
  events: BehaviorEventInput[];
};
export type BehaviorIngestReceipt = {
  accepted: number;
  duplicate: number;
  droppedProps: number;
  rejected: {
    eventId: string;
    reason: 'INVALID_PROPS' | 'UNKNOWN_EVENT' | 'TIME_OUT_OF_RANGE' | 'TOO_LARGE';
  }[];
  queuedAt: string;
  topic: string;
};
export type BehaviorFeatureSnapshot = {};
export type BehaviorTags = { userId: string; dataSource: 'USER_BEHAVIOR_TRACKING'; tags: {}[] };
export type BehaviorFeatureQuery = { userIds: string[]; window?: 'realtime' | '7d' };
export type BehaviorFeatureBatch = {
  dataSource: 'USER_BEHAVIOR_TRACKING';
  items: BehaviorFeatureSnapshot[];
  missing: string[];
};
export type BehaviorMetrics = {
  userId: string;
  computedAt: string;
  dataSource: 'USER_BEHAVIOR_TRACKING';
  metrics: {};
};
export type BehaviorTimeline = {
  userId: string;
  dataSource: 'USER_BEHAVIOR_TRACKING';
  items: {
    eventId: string;
    name: string;
    occurredAt: string;
    page: string;
    module?: string;
    summary: string;
  }[];
  nextBefore: string | null;
};
export type Response901 = {
  code: 'OK';
  message: string;
  data: BehaviorIngestReceipt;
  traceId: string;
};
export type Response902 = {
  code: 'OK';
  message: string;
  data: BehaviorFeatureSnapshot;
  traceId: string;
};
export type Response903 = { code: 'OK'; message: string; data: BehaviorTags; traceId: string };
export type Response904 = {
  code: 'OK';
  message: string;
  data: BehaviorFeatureBatch;
  traceId: string;
};
export type Response905 = { code: 'OK'; message: string; data: BehaviorMetrics; traceId: string };
export type Response906 = { code: 'OK'; message: string; data: BehaviorTimeline; traceId: string };
export type PracticeRecommendationItem = {
  id: string;
  versionId: string;
  subjectId: string;
  knowledgeId: string;
  kind: 'singleChoice' | 'multipleChoice' | 'text' | 'numeric';
  stem: string;
  options: Option[];
  difficulty: 'easy' | 'medium' | 'hard';
  maxScore: number;
  sources: Source[];
  knowledgeVersion?: number | null;
  difficultyGrade?: string;
  knowledgeName?: string;
  related?: boolean;
  reason?: string;
};
export type PracticeRecommendationStatus = {
  pending: boolean;
  ready: boolean;
  attemptId: string | null;
  reason: string;
  retryAfterMs: number;
  level?: number;
  targetDifficulty?: 'easy' | 'medium' | 'hard';
  updatedAt?: string | null;
  stateVersion?: number;
};
export type PracticeRecommendationBatch = {
  pending: boolean;
  ready: boolean;
  attemptId?: string | null;
  reason: string;
  retryAfterMs?: number;
  level?: number;
  targetDifficulty?: 'easy' | 'medium' | 'hard';
  updatedAt?: string | null;
  recommendationId?: string;
  subjectId?: string;
  knowledgeId?: string;
  knowledgeName?: string;
  kind?: string;
  items: PracticeRecommendationItem[];
  stateVersion?: number;
  generatedAt?: string;
  flinkProcessedAt?: string | null;
  stats?: {};
};
export type RecommendationEventReceipt = {
  eventId: string;
  recorded: boolean;
  recommendationId: string;
};
export type PracticeRecommendationsResponse = {
  code: 'OK';
  message: string;
  data: PracticeRecommendationBatch;
  traceId: string;
};
export type PracticeRecommendationStatusResponse = {
  code: 'OK';
  message: string;
  data: PracticeRecommendationStatus;
  traceId: string;
};
export type RecommendationEventResponse = {
  code: 'OK';
  message: string;
  data: RecommendationEventReceipt;
  traceId: string;
};
export type RecommendationStartResponse = {
  code: 'OK';
  message: string;
  data: PracticeSession;
  traceId: string;
};
export type QuestionPreferences = {
  liked: boolean;
  favorite: boolean;
  version?: number;
  questionVersionId?: string;
};
export type QuestionPreferenceInput = {
  action: 'liked' | 'favorite';
  value: boolean;
  sessionId?: string;
};
export type QuestionPreferencesResponse = {
  code: 'OK';
  message: string;
  data: QuestionPreferences;
  traceId: string;
};
export type GlobalSearchInput = {
  keyword: string;
  types?: ('QUESTION' | 'COURSE' | 'ARTICLE' | 'SCHOOL' | 'MAJOR')[];
  pageSize?: number;
  cursor?: string | null;
};
export type SearchItemDTO = {
  id: string;
  bizType: 'QUESTION' | 'COURSE' | 'ARTICLE' | 'SCHOOL' | 'MAJOR';
  bizId: string;
  parentId: string | null;
  sourceTable: 'questions' | 'subjects' | 'knowledge_trees' | 'notices' | 'schools' | 'programs';
  title: string;
  summary: string;
  tags: string[];
  highlight: {};
};
export type GlobalSearchPage = {
  items: SearchItemDTO[];
  total: number;
  hasMore: boolean;
  nextCursor: string | null;
};
export type SearchResourceDetail = {
  bizType: 'QUESTION' | 'COURSE' | 'ARTICLE' | 'SCHOOL' | 'MAJOR';
  bizId: string;
  parentId: string | null;
  data: {};
};
export type SearchRebuildInput = {
  confirmation: 'CREATE_NEW_GLOBAL_INDEX_AND_SWITCH';
  backupReference: string;
};
export type Response_globalSearch = {
  code: 'OK';
  message: string;
  data: GlobalSearchPage;
  traceId: string;
};
export type Response_globalSearchClose = {
  code: 'OK';
  message: string;
  data: { closed: boolean };
  traceId: string;
};
export type Response_searchQuestionDetail = {
  code: 'OK';
  message: string;
  data: SearchResourceDetail;
  traceId: string;
};
export type Response_searchCourseDetail = {
  code: 'OK';
  message: string;
  data: SearchResourceDetail;
  traceId: string;
};
export type Response_searchArticleDetail = {
  code: 'OK';
  message: string;
  data: SearchResourceDetail;
  traceId: string;
};
export type Response_searchSchoolDetail = {
  code: 'OK';
  message: string;
  data: SearchResourceDetail;
  traceId: string;
};
export type Response_searchMajorDetail = {
  code: 'OK';
  message: string;
  data: SearchResourceDetail;
  traceId: string;
};
export type Response_searchAdminStatus = { code: 'OK'; message: string; data: {}; traceId: string };
export type Response_searchAdminReplay = {
  code: 'OK';
  message: string;
  data: { replayed: number };
  traceId: string;
};
export type Response_searchAdminReconcile = {
  code: 'OK';
  message: string;
  data: { enqueued: number };
  traceId: string;
};
export type Response_searchAdminRebuild = {
  code: 'OK';
  message: string;
  data: {};
  traceId: string;
};
export type UploadSessionInput = {
  fileName: string;
  mimeType: string;
  sizeBytes: number;
  purpose: 'qaImage' | 'avatarAudio' | 'interviewAudio' | 'attachment';
  sha256?: string | null;
  chunkSize?: number;
};
export type UploadSession = {
  id: string;
  status: 'open' | 'completed' | 'cancelled';
  fileName: string;
  mimeType: string;
  purpose: 'qaImage' | 'avatarAudio' | 'interviewAudio' | 'attachment';
  sizeBytes: number;
  chunkSize: number;
  totalParts: number;
  receivedParts: number[];
  fileId: string | null;
  expiresAt: string;
};
export type UploadPartAck = {
  uploadId: string;
  index: number;
  sizeBytes: number;
  receivedParts: number[];
  missingParts: number[];
};
export type ChunkedFile = {
  id: string;
  purpose: 'qaImage' | 'avatarAudio' | 'interviewAudio' | 'attachment';
  mimeType: string;
  sizeBytes: number;
  originalName: string | null;
  sha256: string | null;
  createdAt: string;
};
export type Response908 = { code: 'OK'; message: string; data: UploadSession; traceId: string };
export type Response909 = { code: 'OK'; message: string; data: UploadPartAck; traceId: string };
export type Response910 = { code: 'OK'; message: string; data: UploadSession; traceId: string };
export type Response911 = { code: 'OK'; message: string; data: ChunkedFile; traceId: string };
export type ActiveExamSession = {
  id: string;
  paperVersionId: string;
  title: string;
  subject: 'politics' | 'english' | 'math';
  examType: string;
  startedAt: string;
  deadlineAt: string;
  questionCount: number;
  answeredCount: number;
};
export type PlanSubject = { subjectId: string; name: string; weight: number };
export type SubjectWeight = { subjectId: string; weight: number };
export type Response913 = { code: 'OK'; message: string; traceId: string; data: SystemLogsResult };
export type SystemLogEntry = {
  time: string;
  level: 'ERROR' | 'WARN' | 'INFO' | 'DEBUG' | 'TRACE';
  levelLabel: string;
  thread: string;
  traceId: string;
  logger: string;
  message: string;
};
export type SystemLogsResult = {
  file: string;
  path: string;
  source: 'all' | 'error';
  level: 'ALL' | 'ERROR' | 'WARN' | 'INFO' | 'DEBUG' | 'TRACE';
  keyword: string;
  limit: number;
  items: SystemLogEntry[];
  truncated: boolean;
  message: string;
};
export type MsgGroupMember = { id: string; displayName: string };
export type MsgGroupConversation = {
  id: string;
  name: string;
  ownerId: string;
  memberCount: number;
  content: string;
  createdAt: string;
  lastId: number;
  unread: number;
};
export type MsgGroupDetail = {
  id: string;
  name: string;
  ownerId: string;
  memberCount: number;
  members: MsgGroupMember[];
};
export type MsgGroupMessage = {
  id: number;
  groupId: string;
  senderId: string;
  senderName: string;
  clientId: string;
  content: string;
  createdAt: string;
};
export type MsgGroupHistory = { items: MsgGroupMessage[]; hasMore: boolean; group: MsgGroupDetail };
export type MsgGroupReadResult = { lastReadId: number; unread: number };
export type MsgGroupCreateInput = { name: string; memberIds: string[] };
export type MsgGroupMessageInput = { content: string; clientId: string };
export type MsgGroupReadInput = { lastReadId: number };
export type Response_groupList = {
  code: 'OK';
  message: string;
  data: { items: MsgGroupConversation[] };
  traceId: string;
};
export type Response_groupCreate = {
  code: 'OK';
  message: string;
  data: MsgGroupDetail;
  traceId: string;
};
export type Response_groupDetail = {
  code: 'OK';
  message: string;
  data: MsgGroupDetail;
  traceId: string;
};
export type Response_groupHistory = {
  code: 'OK';
  message: string;
  data: MsgGroupHistory;
  traceId: string;
};
export type Response_groupSend = {
  code: 'OK';
  message: string;
  data: MsgGroupMessage;
  traceId: string;
};
export type Response_groupRead = {
  code: 'OK';
  message: string;
  data: MsgGroupReadResult;
  traceId: string;
};
export interface Operations {
  op001: { input: {}; output: Csrf };
  op002: { input: { body: LoginInput }; output: AuthIdentity };
  op003: { input: {}; output: undefined };
  op004: { input: {}; output: Profile };
  op005: { input: { body: ProfileInput }; output: Profile };
  op006: { input: { body: FormData }; output: File };
  op007: { input: { path: { id: string } }; output: Blob };
  op008: { input: { path: { id: string } }; output: undefined };
  op009: { input: { path: { id: string } }; output: Job };
  op010: { input: {}; output: EventPayload };
  op011: { input: { query?: { shapeId?: string } }; output: AvatarAssets };
  op012: { input: {}; output: AvatarPreferences };
  op013: { input: { body: AvatarPreferences }; output: AvatarPreferences };
  op014: { input: { body: AvatarInteractionInput }; output: Accepted };
  op015: { input: { body: CheckinInput }; output: Checkin };
  op016: { input: { query: { date: string } }; output: Supervision };
  op017: { input: {}; output: ReminderPreferences };
  op018: { input: { body: ReminderPreferences }; output: ReminderPreferences };
  op019: {
    input: {
      query: {
        keyword?: string;
        major?: string;
        school?: string;
        schoolExact?: boolean;
        region?: string;
        year: number;
        score?: number;
        difficulty?: 'easy' | 'medium' | 'hard';
        page?: number;
        pageSize?: number;
        cursor?: string;
      };
    };
    output: ProgramPage;
  };
  op020: { input: { body: RecommendationInput }; output: ProgramRecommendations };
  op021: {
    input: {
      path: { id: string };
      query: { year: number; metricTypes?: ('scoreLine' | 'enrollment' | 'admissionRatio')[] };
    };
    output: ProgramFacts;
  };
  op022: { input: { body: ComparisonInput }; output: ProgramComparison };
  op023: { input: { body: EvaluationInput }; output: Accepted };
  op024: { input: { path: { id: string } }; output: SchoolEvaluation };
  op025: {
    input: { query: { subject: 'politics' | 'english' | 'math'; examType: string; year: number } };
    output: KnowledgeTree;
  };
  op026: { input: { body: PublicExplanationInput }; output: Accepted };
  op027: {
    input: {
      query: {
        subject: 'politics' | 'english' | 'math';
        type: 'highFrequency' | 'errorProne' | 'memorize';
      };
    };
    output: ExamPoints;
  };
  op028: { input: { body: EnglishTaskInput }; output: Accepted };
  op029: { input: { body: PoliticsTaskInput }; output: Accepted };
  op030: { input: { body: MathTaskInput }; output: Accepted };
  op031: {
    input: {
      query: {
        discipline:
          | 'computer'
          | 'electronicInformation'
          | 'education'
          | 'educationMaster'
          | 'economics'
          | 'finance'
          | 'appliedStatistics'
          | 'taxation'
          | 'internationalBusiness'
          | 'insurance'
          | 'assetValuation'
          | 'managementJoint'
          | 'management'
          | 'statistics'
          | 'law'
          | 'politicalScience'
          | 'marxism'
          | 'sociology'
          | 'publicSecurity'
          | 'psychology'
          | 'sport'
          | 'internationalChinese'
          | 'chinese'
          | 'foreignLanguages'
          | 'journalism'
          | 'historyStudies'
          | 'archaeology'
          | 'arts'
          | 'philosophy'
          | 'mathematics'
          | 'physics'
          | 'chemistry'
          | 'geographyEarth'
          | 'lifeScience'
          | 'biomedicalEngineering'
          | 'mechanicsMechanical'
          | 'energyElectrical'
          | 'materialsChemical'
          | 'textileLight'
          | 'civilArchitecture'
          | 'transport'
          | 'surveying'
          | 'environment'
          | 'resources'
          | 'safety'
          | 'food'
          | 'aerospaceDefense'
          | 'agronomy'
          | 'animalVeterinary'
          | 'forestry'
          | 'agricultureMaster'
          | 'military'
          | 'clinicalMedicine'
          | 'basicMedicine'
          | 'tcm'
          | 'stomatology'
          | 'publicHealth'
          | 'pharmacy'
          | 'chinesePharmacy'
          | 'nursing'
          | 'medicalTechnology';
        programId?: string;
        year?: number;
      };
    };
    output: Subjects;
  };
  op032: { input: { query: { subjectId: string; bookEdition?: string } }; output: KnowledgeTree };
  op033: { input: { body: BookExplanationInput }; output: Accepted };
  op034: {
    input: {
      query: {
        subjectId: string;
        year?: number;
        knowledgeId?: string;
        page?: number;
        pageSize?: number;
      };
    };
    output: PastQuestionPage;
  };
  op035: { input: { body: ProfessionalExplanationInput }; output: Accepted };
  op036: { input: { body: PredictionInput }; output: Accepted };
  op037: { input: { body: ConversationInput }; output: Conversation };
  op038: { input: { body: RecognitionInput }; output: Accepted };
  op039: { input: { path: { id: string }; body: QaMessageInput }; output: MessageAccepted };
  op040: {
    input: { path: { id: string }; query?: { page?: number; pageSize?: number } };
    output: MessagePage;
  };
  op041: { input: { path: { id: string } }; output: QaMessage };
  op042: { input: { path: { id: string }; body: CancelMessageInput }; output: QaMessage };
  op043: { input: { body: PracticeSessionInput }; output: PracticeSession };
  op044: { input: { path: { id: string } }; output: PracticeSession };
  op045: { input: { path: { id: string }; body: PracticeAttemptInput }; output: PracticeAttempt };
  op046: {
    input: {
      query?: {
        subjectId?: string;
        knowledgeId?: string;
        page?: number;
        pageSize?: number;
        status?: 'pending' | 'mastered' | 'all';
        source?: 'required' | 'professional';
        courseName?: string;
      };
    };
    output: WrongItemPage;
  };
  op047: {
    input: { path: { id: string }; query?: { page?: number; pageSize?: number } };
    output: AttemptPage;
  };
  op048: {
    input: {
      query: { questionId: string; knowledgeId: string; difficulty: 'easy' | 'medium' | 'hard' };
    };
    output: SimilarQuestions;
  };
  op049: {
    input: { query: { subjectId: string; timeRange: 'week' | 'month' | 'all' } };
    output: KnowledgeProgress;
  };
  op050: { input: { body: PlanInput }; output: Accepted };
  op051: {
    input: { path: { id: string }; query: { view: 'day' | 'week' | 'month'; date: string } };
    output: Plan;
  };
  op052: { input: { path: { id: string; taskId: string }; body: PlanTaskPatch }; output: PlanTask };
  op053: { input: { path: { id: string }; body: PlanConfirmInput }; output: Plan };
  op054: { input: { path: { id: string }; body: PlanAdjustmentInput }; output: Accepted };
  op055: {
    input: { path: { id: string; taskId: string }; body: CompleteTaskInput };
    output: PlanTask;
  };
  op056: {
    input: { path: { id: string }; query: { timeRange: 'week' | 'month' | 'all' } };
    output: PlanProgress;
  };
  op057: {
    input: {
      query: {
        subject: 'politics' | 'english' | 'math';
        examType: string;
        year?: number;
        page?: number;
        pageSize?: number;
      };
    };
    output: PaperPage;
  };
  op058: { input: { body: ExamStartInput }; output: ExamSession };
  op059: { input: { path: { id: string } }; output: ExamSession };
  op060: {
    input: { path: { id: string; qid: string }; body: ExamAnswerInput };
    output: SavedAnswer;
  };
  op061: { input: { path: { id: string }; body: ExamSubmitInput }; output: Submission };
  op062: { input: { path: { id: string } }; output: ExamResult };
  op063: {
    input: {
      path: { id: string };
      query: { paperVersionId: string; page?: number; pageSize?: number };
    };
    output: Ranking;
  };
  op148: {
    input: {
      path: { id: string };
      query: { paperVersionId: string; page?: number; pageSize?: number };
    };
    output: ExamAttemptPage;
  };
  op064: { input: { body: ScoreEstimateInput }; output: Accepted };
  op065: { input: { body: InterviewInput }; output: Interview };
  op066: { input: { path: { id: string }; body: InterviewTurnInput }; output: Accepted };
  op067: { input: { path: { id: string }; body: InterviewFinishInput }; output: Accepted };
  op068: { input: { path: { id: string } }; output: InterviewReport };
  op069: { input: { body: IntroductionReviewInput }; output: Accepted };
  op070: {
    input: { query: { type: 'etiquette' | 'process'; programId: string } };
    output: InterviewGuidance;
  };
  op071: { input: { body: StudyEvent }; output: StudyEventSaved };
  op072: {
    input: { query: { from: string; to: string; subjectId?: string; timezone: 'Asia/Shanghai' } };
    output: Dashboard;
  };
  op073: {
    input: { query: { subjectId: string; from: string; to: string } };
    output: WeaknessRadar;
  };
  op074: {
    input: { query: { weekStart: string; timezone: 'Asia/Shanghai' } };
    output: WeeklyReport;
  };
  op075: {
    input: {
      query: {
        programId?: string;
        region?: string;
        year: number;
        page?: number;
        pageSize?: number;
      };
    };
    output: NoticePage;
  };
  op076: {
    input: { path: { id: string }; query: { fromVersion: number; toVersion: number } };
    output: NoticeChanges;
  };
  op077: { input: {}; output: NewsFollows };
  op078: { input: { body: NewsFollows }; output: NewsFollows };
  op079: {
    input: { query: { year: number; region?: string; programId?: string } };
    output: Milestones;
  };
  op080: {
    input: {
      query?: { afterEventId?: string; unreadOnly?: boolean; page?: number; pageSize?: number };
    };
    output: NotificationPage;
  };
  op081: { input: { path: { id: string }; body: NotificationReadInput }; output: Notification };
  op082: { input: { body: AuthRegisterInput }; output: AuthIdentity };
  op083: { input: { body: AuthLoginInput }; output: AuthIdentity };
  op084: { input: {}; output: AuthIdentity };
  op085: { input: {}; output: undefined };
  op086: { input: { body: FormData }; output: ChatAttachmentCreated };
  op087: { input: {}; output: TeacherStudentList };
  op088: { input: { path: { id: string } }; output: TeacherStudentSummary };
  op089: { input: {}; output: TeachingTaskList };
  op090: { input: { body: TeachingTaskInput }; output: TeachingTask };
  op091: { input: { path: { id: string }; body: TeachingVersionInput }; output: TeachingTask };
  op092: { input: {}; output: TeachingTeacherList };
  op093: { input: { path: { id: string } }; output: TeacherConnection };
  op094: { input: { path: { id: string } }; output: TeacherConnection };
  op095: { input: {}; output: TeachingTaskList };
  op096: { input: { path: { id: string }; body: TeachingVersionInput }; output: TeachingTask };
  op097: { input: {}; output: StudyModeSetting };
  op098: { input: { body: StudyModeSetting }; output: StudyModeSetting };
  op099: { input: { query?: { date?: string } }; output: StudySupervisionState };
  op100: {
    input: { path: { taskId: string }; body: StudySupervisionTaskAction };
    output: StudySupervisionTaskResult;
  };
  op101: { input: {}; output: TeachingClassList };
  op102: { input: { body: TeachingClassInput }; output: TeachingClassReference };
  op103: { input: {}; output: TeachingClassList };
  op104: { input: { body: TeachingClassJoinInput }; output: TeachingClassReference };
  op105: { input: { path: { id: string }; body: TeachingSubmissionInput }; output: TeachingTask };
  op106: { input: { path: { id: string }; body: TeachingGradeInput }; output: TeachingTask };
  op107: { input: { path: { id: string } }; output: TeachingClassReference };
  op108: {
    input: { path: { id: string }; body: TeachingClassTaskInput };
    output: TeachingClassPublishResult;
  };
  op109: { input: { path: { id: string } }; output: TeacherStudentList };
  op110: { input: { body: TeachingBatchInput }; output: TeachingClassPublishResult };
  op111: { input: { path: { id: string }; body: FormData }; output: TeachingTask };
  op112: { input: { path: { id: string } }; output: Blob };
  op113: { input: { path: { id: string } }; output: Blob };
  op114: { input: { body: Request114 }; output: AuthIdentity };
  op115: { input: { body: Request115 }; output: {} };
  op116: { input: { body: Request116 }; output: undefined };
  op117: {
    input: { body: Request117 };
    output: { email: string; legacy: boolean; bootstrap: boolean };
  };
  op118: { input: { body: Request118 }; output: undefined };
  op119: { input: { body: Request119 }; output: {} };
  op120: { input: { body: Request120 }; output: undefined };
  op121: {
    input: { query?: { page?: number; email?: string; role?: 'STUDENT' | 'TEACHER' | 'ADMIN' } };
    output: {};
  };
  op122: { input: {}; output: {} };
  op123: { input: { path: { id: string } }; output: {} };
  op124: { input: { path: { id: string }; body: Request124 }; output: {} };
  op125: { input: { path: { id: string }; body: Request125 }; output: {} };
  op126: { input: { path: { id: string }; body: Request126 }; output: {} };
  op127: { input: { path: { id: string }; body: Request127 }; output: {} };
  op128: { input: { path: { id: string }; body: Request128 }; output: {} };
  op129: { input: { path: { id: string }; body: Request129 }; output: {} };
  op130: { input: { body: Request130 }; output: {} };
  op131: { input: { path: { id: string }; body: Request131 }; output: {} };
  op132: { input: {}; output: {} };
  op133: { input: {}; output: {} };
  op134: { input: { path: { role: string }; body: Request134 }; output: {} };
  op135: { input: { path: { role: string }; body: Request135 }; output: {} };
  op136: { input: { query?: { page?: number } }; output: {} };
  op137: { input: {}; output: {} };
  op138: { input: { body: Request138 }; output: {} };
  op139: { input: { query: { subjectId: string; studentId?: string } }; output: MasteryEstimates };
  op140: { input: { query: { subjectId: string } }; output: KnowledgeRecommendations };
  op141: {
    input: { query?: { subjectId?: string; page?: number; pageSize?: number; asOf?: string } };
    output: TrainingSequencePage;
  };
  msg001: { input: {}; output: MsgOverview };
  msg002: { input: { query: { q: string } }; output: { items: MsgSearchPerson[] } };
  msg003: { input: {}; output: { items: MsgPerson[] } };
  msg004: { input: { path: { id: string } }; output: { id: string } };
  msg005: { input: {}; output: { items: MsgFriendRequest[] } };
  msg006: { input: { body: MsgApplyInput }; output: { id: string } };
  msg007: { input: { path: { id: string }; body: MsgRespondInput }; output: { id: string } };
  msg008: { input: {}; output: { items: MsgConversation[] } };
  msg009: {
    input: { path: { id: string }; query?: { before?: number; limit?: number } };
    output: MsgHistory;
  };
  msg010: { input: { path: { id: string }; body: MsgSendInput }; output: MsgChat };
  msg011: { input: { path: { id: string }; body: MsgReadInput }; output: { lastReadId: number } };
  msg012: { input: { query?: { before?: number; limit?: number } }; output: MsgNoticePage };
  msg013: { input: { path: { id: string } }; output: { id: number } };
  msg014: { input: {}; output: { read: boolean } };
  authRefresh: { input: {}; output: undefined };
  schoolOptions: { input: { query?: { year?: number } }; output: SchoolOptions };
  op142: { input: { path: { id: string } }; output: WrongItem };
  op143: { input: { path: { id: string } }; output: PracticeSession };
  op907: { input: { path: { id: string; attachmentId: string } }; output: Blob };
  op144: {
    input: {
      query: {
        subjectId: string;
        knowledgeId?: string;
        kind?: 'singleChoice' | 'multipleChoice' | 'text' | 'numeric';
        attemptId?: string;
        limit?: number;
      };
    };
    output: PracticeRecommendationBatch;
  };
  op145: {
    input: {
      query?: {
        subjectId?: string;
        knowledgeId?: string;
        kind?: 'singleChoice' | 'multipleChoice' | 'text' | 'numeric';
        attemptId?: string;
      };
    };
    output: PracticeRecommendationStatus;
  };
  op146: {
    input: {
      path: { id: string };
      body: { eventType: 'exposure' | 'click' | 'dismiss'; itemId?: string; sessionId?: string };
    };
    output: RecommendationEventReceipt;
  };
  op147: { input: { path: { id: string } }; output: PracticeSession };
  op901: { input: { body: BehaviorEventBatch }; output: BehaviorIngestReceipt };
  op902: {
    input: { path: { userId: string }; query?: { window?: 'realtime' | '7d' } };
    output: BehaviorFeatureSnapshot;
  };
  op903: {
    input: { path: { userId: string }; query?: { minConfidence?: number } };
    output: BehaviorTags;
  };
  op904: { input: { body: BehaviorFeatureQuery }; output: BehaviorFeatureBatch };
  op905: { input: { path: { userId: string } }; output: BehaviorMetrics };
  op906: {
    input: { path: { userId: string }; query?: { limit?: number; before?: string } };
    output: BehaviorTimeline;
  };
  questionPreferencesGet: { input: { path: { id: string } }; output: QuestionPreferences };
  questionPreferencesPut: {
    input: { path: { id: string }; body: QuestionPreferenceInput };
    output: QuestionPreferences;
  };
  globalSearch: { input: { body: GlobalSearchInput }; output: GlobalSearchPage };
  globalSearchClose: { input: { body: GlobalSearchInput }; output: { closed: boolean } };
  searchQuestionDetail: { input: { path: { id: string } }; output: SearchResourceDetail };
  searchCourseDetail: {
    input: { path: { source: 'subjects' | 'knowledge_trees'; id: string } };
    output: SearchResourceDetail;
  };
  searchArticleDetail: { input: { path: { id: string } }; output: SearchResourceDetail };
  searchSchoolDetail: {
    input: { path: { id: string }; query?: { page?: number } };
    output: SearchResourceDetail;
  };
  searchMajorDetail: {
    input: { path: { id: string }; query?: { parentId?: string } };
    output: SearchResourceDetail;
  };
  searchAdminStatus: { input: {}; output: {} };
  searchAdminReplay: {
    input: { path: { pipeline: 'global' | 'program'; id: number } };
    output: { replayed: number };
  };
  searchAdminReconcile: { input: {}; output: { enqueued: number } };
  searchAdminRebuild: { input: { body: SearchRebuildInput }; output: {} };
  op908: { input: { body: UploadSessionInput }; output: UploadSession };
  op909: {
    input: { path: { uploadId: string; index: number }; body: string };
    output: UploadPartAck;
  };
  op910: { input: { path: { uploadId: string } }; output: UploadSession };
  op912: { input: { path: { uploadId: string } }; output: undefined };
  op911: { input: { path: { uploadId: string } }; output: ChunkedFile };
  securityHandshake: { input: {}; output: SecurityHandshake };
  teachingTaskDetail: { input: { path: { id: string } }; output: TeachingTask };
  op913: {
    input: {
      query?: {
        source?: 'all' | 'error';
        level?: 'ALL' | 'ERROR' | 'WARN' | 'INFO' | 'DEBUG' | 'TRACE';
        keyword?: string;
        limit?: number;
      };
    };
    output: SystemLogsResult;
  };
  groupList: { input: {}; output: { items: MsgGroupConversation[] } };
  groupCreate: { input: { body: MsgGroupCreateInput }; output: MsgGroupDetail };
  groupDetail: { input: { path: { id: string } }; output: MsgGroupDetail };
  groupHistory: {
    input: { path: { id: string }; query?: { before?: number; limit?: number } };
    output: MsgGroupHistory;
  };
  groupSend: {
    input: { path: { id: string }; body: MsgGroupMessageInput };
    output: MsgGroupMessage;
  };
  groupRead: {
    input: { path: { id: string }; body: MsgGroupReadInput };
    output: MsgGroupReadResult;
  };
}

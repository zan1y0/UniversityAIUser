/**
 * 文件说明：OpenAPI 自动生成的接口类型及操作定义，供前端请求和响应提供类型约束；由生成脚本维护。
 */
// 从 contracts/openapi.json 生成；禁止手工修改。
export const CONTRACT_VERSION = "1.8.0-school-decisions";
/**
 * Source：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：title、url、publisher、publishedAt、retrievedAt、version。
 * 必填：title、url、publisher、publishedAt、retrievedAt、version；其余字段按契约可选，具体可空性见类型。
 */
export type Source = { "title": string; "url": string; "publisher": string; "publishedAt": (string) | (null); "retrievedAt": string; "version": string };
/**
 * CurrentUser：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、loginName、displayName。
 * 必填：id、loginName、displayName；其余字段按契约可选，具体可空性见类型。
 */
export type CurrentUser = { "id": string; "loginName": string; "displayName": string };
/**
 * Baseline：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：subjectId、score、maxScore。
 * 必填：subjectId、score、maxScore；其余字段按契约可选，具体可空性见类型。
 */
export type Baseline = { "subjectId": string; "score": number; "maxScore": number };
/**
 * Profile：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：user、undergraduateMajor、targetProgramId、targetDate、dailyMinutes、timezone、baseline、activePlanId、version。
 * 必填：user、undergraduateMajor、targetProgramId、targetDate、dailyMinutes、timezone、baseline、activePlanId、version；其余字段按契约可选，具体可空性见类型。
 */
export type Profile = { "user": CurrentUser; "undergraduateMajor": string; "targetProgramId": (string) | (null); "targetDate": (string) | (null); "dailyMinutes": number; "timezone": "Asia/Shanghai"; "baseline": (Baseline)[]; "activePlanId": (string) | (null); "version": number };
/**
 * ProfileInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：undergraduateMajor、targetProgramId、targetDate、dailyMinutes、timezone、baseline、version。
 * 必填：undergraduateMajor、targetProgramId、targetDate、dailyMinutes、timezone、baseline、version；其余字段按契约可选，具体可空性见类型。
 */
export type ProfileInput = { "undergraduateMajor": string; "targetProgramId": (string) | (null); "targetDate": (string) | (null); "dailyMinutes": number; "timezone": "Asia/Shanghai"; "baseline": (Baseline)[]; "version": number };
/**
 * Csrf：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：token、headerName。
 * 必填：token、headerName；其余字段按契约可选，具体可空性见类型。
 */
export type Csrf = { "token": string; "headerName": "X-CSRF-Token" };
/**
 * LoginInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：email、password。
 * 必填：email、password；其余字段按契约可选，具体可空性见类型。
 */
export type LoginInput = { "email": string; "password": string };
/**
 * File：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、purpose、mimeType、sizeBytes、durationSeconds、createdAt。
 * 必填：id、purpose、mimeType、sizeBytes、durationSeconds、createdAt；其余字段按契约可选，具体可空性见类型。
 */
export type File = { "id": string; "purpose": "qaImage" | "avatarAudio" | "interviewAudio"; "mimeType": "image/jpeg" | "image/png" | "image/webp" | "audio/wav" | "audio/mpeg" | "audio/webm" | "audio/ogg"; "sizeBytes": number; "durationSeconds": (number) | (null); "createdAt": string };
/**
 * FileInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：file、purpose。
 * 必填：file、purpose；其余字段按契约可选，具体可空性见类型。
 */
export type FileInput = { "file": string; "purpose": "qaImage" | "avatarAudio" | "interviewAudio" };
/**
 * Option：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、text。
 * 必填：id、text；其余字段按契约可选，具体可空性见类型。
 */
export type Option = { "id": string; "text": string };
/**
 * Question：练习和模考试题展示 DTO，绝不包含正确答案或解析。非选择题 options=[]。
 * 字段：id、versionId、subjectId、knowledgeId、kind、stem、options、difficulty、maxScore、sources、knowledgeVersion、difficultyGrade。
 * 必填：id、versionId、subjectId、knowledgeId、kind、stem、options、difficulty、maxScore、sources；其余字段按契约可选，具体可空性见类型。
 */
export type Question = { "id": string; "versionId": string; "subjectId": string; "knowledgeId": string; "kind": "singleChoice" | "multipleChoice" | "text" | "numeric"; "stem": string; "options": (Option)[]; "difficulty": "easy" | "medium" | "hard"; "maxScore": number; "sources": (Source)[]; "knowledgeVersion"?: (number) | (null); "difficultyGrade"?: ("easy" | "medium" | "hard") | (null) };
/**
 * Answer：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 */
export type Answer = ({ "kind": "singleChoice"; "optionId": string }) | ({ "kind": "multipleChoice"; "optionIds": (string)[] }) | ({ "kind": "text"; "content": string }) | ({ "kind": "numeric"; "value": string });
/**
 * KnowledgeNode：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、parentId、name、depth、order、subjectId、prerequisiteIds、category、level、knowledgeVersion。
 * 必填：id、parentId、name、depth、order、subjectId；其余字段按契约可选，具体可空性见类型。
 */
export type KnowledgeNode = { "id": string; "parentId": (string) | (null); "name": string; "depth": number; "order": number; "subjectId": string; "prerequisiteIds"?: ((string)[]) | (null); "category"?: ("concept" | "calculation" | "memorization") | (null); "level"?: (number) | (null); "knowledgeVersion"?: (number) | (null) };
/**
 * KnowledgeTree：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：subjectId、examType、year、edition、nodes、sources。
 * 必填：subjectId、examType、year、edition、nodes、sources；其余字段按契约可选，具体可空性见类型。
 */
export type KnowledgeTree = { "subjectId": string; "examType": string; "year": number; "edition": string; "nodes": (KnowledgeNode)[]; "sources": (Source)[] };
/**
 * Explanation：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：kind、title、summary、steps、hints、method、sources、modelVersion。
 * 必填：kind、title、summary、steps、hints、method、sources、modelVersion；其余字段按契约可选，具体可空性见类型。
 */
export type Explanation = { "kind": "explanation"; "title": string; "summary": string; "steps": (string)[]; "hints": (string)[]; "method": string; "sources": (Source)[]; "modelVersion": string };
/**
 * StudyFeedback：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：kind、taskType、content、corrections、suggestions、sources、modelVersion。
 * 必填：kind、taskType、content、corrections、suggestions、sources、modelVersion；其余字段按契约可选，具体可空性见类型。
 */
export type StudyFeedback = { "kind": "studyFeedback"; "taskType": "vocabulary" | "sentence" | "composition" | "syllabus" | "prediction" | "recitation" | "currentAffairs" | "derivation" | "classification" | "guidance"; "content": string; "corrections": (string)[]; "suggestions": (string)[]; "sources": (Source)[]; "modelVersion": string };
/**
 * AvatarAsset：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：shapeId、name、previewUrl、assetUrl、actionCodes、voices。
 * 必填：shapeId、name、previewUrl、assetUrl、actionCodes、voices；其余字段按契约可选，具体可空性见类型。
 */
export type AvatarAsset = { "shapeId": string; "name": string; "previewUrl": string; "assetUrl": string; "actionCodes": ("idle" | "speak" | "encourage" | "remind" | "celebrate")[]; "voices": (string)[] };
/**
 * AvatarPreferences：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：shapeId、mode、voice、reminderTime、version。
 * 必填：shapeId、mode、voice、reminderTime、version；其余字段按契约可选，具体可空性见类型。
 */
export type AvatarPreferences = { "shapeId": string; "mode": "scholar" | "gentle" | "strict"; "voice": string; "reminderTime": string; "version": number };
/**
 * AvatarInteractionInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 */
export type AvatarInteractionInput = ({ "text": string; "contextId": string }) | ({ "fileId": string; "contextId": string });
/**
 * AvatarInteraction：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：kind、text、transcript、audioFileId、actionCode、sources、modelVersion。
 * 必填：kind、text、transcript、audioFileId、actionCode、sources、modelVersion；其余字段按契约可选，具体可空性见类型。
 */
export type AvatarInteraction = { "kind": "avatarInteraction"; "text": string; "transcript": (string) | (null); "audioFileId": (string) | (null); "actionCode": "idle" | "speak" | "encourage" | "remind" | "celebrate"; "sources": (Source)[]; "modelVersion": string };
/**
 * Checkin：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、localDate、streakDays、createdAt。
 * 必填：id、localDate、streakDays、createdAt；其余字段按契约可选，具体可空性见类型。
 */
export type Checkin = { "id": string; "localDate": string; "streakDays": number; "createdAt": string };
/**
 * ReminderPreferences：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：enabled、time、mode、version。
 * 必填：enabled、time、mode、version；其余字段按契约可选，具体可空性见类型。
 */
export type ReminderPreferences = { "enabled": boolean; "time": string; "mode": "scholar" | "gentle" | "strict"; "version": number };
/**
 * Supervision：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：date、plannedTasks、completedTasks、overdueTaskIds、message、mode。
 * 必填：date、plannedTasks、completedTasks、overdueTaskIds、message、mode；其余字段按契约可选，具体可空性见类型。
 */
export type Supervision = { "date": string; "plannedTasks": number; "completedTasks": number; "overdueTaskIds": (string)[]; "message": string; "mode": "scholar" | "gentle" | "strict" };
/**
 * Program：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、schoolName、programName、major、region、year、difficulty、scoreLine、enrollment、admissionRatio、sources、snapshotId。
 * 必填：id、schoolName、programName、major、region、year、difficulty、scoreLine、enrollment、admissionRatio、sources、snapshotId；其余字段按契约可选，具体可空性见类型。
 */
export type Program = { "id": string; "schoolName": string; "programName": string; "major": string; "region": string; "year": number; "difficulty": "easy" | "medium" | "hard"; "scoreLine": (number) | (null); "enrollment": (number) | (null); "admissionRatio": (number) | (null); "sources": (Source)[]; "snapshotId": string };
/**
 * ProgramFacts：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：program、metrics、missingFields、analysis。
 * 必填：program、metrics、missingFields；其余字段按契约可选，具体可空性见类型。
 */
export type ProgramFacts = { "program": Program; "metrics": ({ "type": "scoreLine" | "enrollment" | "admissionRatio"; "year": number; "value": (number) | (null); "unit": "points" | "persons" | "ratio"; "sources": (Source)[] })[]; "missingFields": (string)[]; "analysis"?: ProgramRecommendation };
/**
 * RecommendationInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：undergraduateMajor、regions、year、estimatedScore、difficulty、targetMajor、studyMode、mathExam、scoreScale、page、pageSize。
 * 必填：undergraduateMajor、year、difficulty；其余字段按契约可选，具体可空性见类型。
 */
export type RecommendationInput = { "undergraduateMajor": string; "regions"?: (string)[]; "year": number; "estimatedScore"?: number; "difficulty": "easy" | "medium" | "hard"; "targetMajor"?: string; "studyMode"?: "全日制" | "非全日制"; "mathExam"?: "any" | "math1" | "math2" | "math3"; "scoreScale"?: 300 | 500; "page"?: number; "pageSize"?: number };
/**
 * ProgramRecommendation：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：program、matchScore、reasons、risks、tier、studyMode、referenceScore、scoreGap、scoreHistory、examSubjects、degreeType、scoreScale、scoreVolatility、scoreChange、enrollmentChange、enrollmentBasis、dataQuality、factors、missingFields。
 * 必填：program、matchScore、reasons、risks、tier、studyMode、referenceScore、scoreGap、scoreHistory；其余字段按契约可选，具体可空性见类型。
 */
export type ProgramRecommendation = { "program": Program; "matchScore": (number) | (null); "reasons": (string)[]; "risks": (string)[]; "tier": "reach" | "match" | "safety" | "highRisk" | "pending"; "studyMode": (string) | (null); "referenceScore": (number) | (null); "scoreGap": (number) | (null); "scoreHistory": (RecommendationScoreSample)[]; "examSubjects"?: (string) | (null); "degreeType"?: (string) | (null); "scoreScale"?: (300 | 500) | (null); "scoreVolatility"?: (number) | (null); "scoreChange"?: (number) | (null); "enrollmentChange"?: (number) | (null); "enrollmentBasis"?: (string) | (null); "dataQuality"?: "sufficient" | "limited"; "factors"?: (RecommendationFactor)[]; "missingFields"?: (string)[] };
/**
 * ProgramComparison：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：year、programs。
 * 必填：year、programs；其余字段按契约可选，具体可空性见类型。
 */
export type ProgramComparison = { "year": number; "programs": (ProgramFacts)[] };
/**
 * SchoolEvaluation：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：kind、id、programId、status、probability、reason、missingFields、risks、sources、modelVersion、calibrationVersion、snapshotId、createdAt。
 * 必填：kind、id、programId、status、probability、reason、missingFields、risks、sources、modelVersion、calibrationVersion、snapshotId、createdAt；其余字段按契约可选，具体可空性见类型。
 */
export type SchoolEvaluation = { "kind": "schoolEvaluation"; "id": string; "programId": string; "status": "completed" | "insufficient_data"; "probability": (number) | (null); "reason": string; "missingFields": (string)[]; "risks": (string)[]; "sources": (Source)[]; "modelVersion": string; "calibrationVersion": (string) | (null); "snapshotId": string; "createdAt": string };
/**
 * Subject：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、name、discipline、programId、year、bookIds。
 * 必填：id、name、discipline、programId、year、bookIds；其余字段按契约可选，具体可空性见类型。
 */
export type Subject = { "id": string; "name": string; "discipline": "computer" | "education" | "economicsManagement" | "medicine"; "programId": string; "year": number; "bookIds": (string)[] };
/**
 * ExamPoint：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：knowledgeId、title、type、content、sources。
 * 必填：knowledgeId、title、type、content、sources；其余字段按契约可选，具体可空性见类型。
 */
export type ExamPoint = { "knowledgeId": string; "title": string; "type": "highFrequency" | "errorProne" | "memorize"; "content": string; "sources": (Source)[] };
/**
 * Prediction：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：kind、subjectId、targetYear、points、disclaimer、sources、modelVersion。
 * 必填：kind、subjectId、targetYear、points、disclaimer、sources、modelVersion；其余字段按契约可选，具体可空性见类型。
 */
export type Prediction = { "kind": "prediction"; "subjectId": string; "targetYear": number; "points": ({ "knowledgeId": string; "reason": string; "frequency": number; "confidence": number })[]; "disclaimer": string; "sources": (Source)[]; "modelVersion": string };
/**
 * Recognition：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：kind、id、fileId、subjectId、text、confidence、requiresConfirmation、createdAt。
 * 必填：kind、id、fileId、subjectId、text、confidence、requiresConfirmation、createdAt；其余字段按契约可选，具体可空性见类型。
 */
export type Recognition = { "kind": "recognition"; "id": string; "fileId": string; "subjectId": string; "text": string; "confidence": number; "requiresConfirmation": true; "createdAt": string };
/**
 * Conversation：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、subjectId、contextVersion、createdAt、updatedAt。
 * 必填：id、subjectId、contextVersion、createdAt、updatedAt；其余字段按契约可选，具体可空性见类型。
 */
export type Conversation = { "id": string; "subjectId": string; "contextVersion": number; "createdAt": string; "updatedAt": string };
/**
 * QaMessageInput：文字与已确认 OCR 输入二选一。拍照题仅给解题思路，不返回最终答案。
 */
export type QaMessageInput = ({ "subjectId": string; "text": string; "requestId": string; "contextVersion": number }) | ({ "subjectId": string; "recognitionId": string; "confirmedText": string; "requestId": string; "contextVersion": number });
/**
 * QaGuidance：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：steps、hints、method、sources、modelVersion。
 * 必填：steps、hints、method、sources、modelVersion；其余字段按契约可选，具体可空性见类型。
 */
export type QaGuidance = { "steps": (string)[]; "hints": (string)[]; "method": string; "sources": (Source)[]; "modelVersion": string };
/**
 * QaMessage：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、conversationId、role、inputText、status、guidance、contextVersion、version、createdAt。
 * 必填：id、conversationId、role、inputText、status、guidance、contextVersion、version、createdAt；其余字段按契约可选，具体可空性见类型。
 */
export type QaMessage = { "id": string; "conversationId": string; "role": "user" | "assistant"; "inputText": string; "status": "queued" | "running" | "completed" | "failed_retryable" | "failed" | "cancelled"; "guidance": (QaGuidance) | (null); "contextVersion": number; "version": number; "createdAt": string };
/**
 * QaResult：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：kind、message。
 * 必填：kind、message；其余字段按契约可选，具体可空性见类型。
 */
export type QaResult = { "kind": "qa"; "message": QaMessage };
/**
 * PracticeSession：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、type、subjectId、knowledgeId、difficulty、questions、createdAt。
 * 必填：id、type、subjectId、knowledgeId、difficulty、questions、createdAt；其余字段按契约可选，具体可空性见类型。
 */
export type PracticeSession = { "id": string; "type": "daily" | "weekly" | "special"; "subjectId": string; "knowledgeId": (string) | (null); "difficulty": "easy" | "medium" | "hard"; "questions": (Question)[]; "createdAt": string };
/**
 * PracticeAttempt：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、sessionId、questionVersionId、answer、correct、score、maxScore、correctAnswer、explanation、wrongItemId、createdAt、durationMs、changed、knowledgeId、subjectId、knowledgeVersion、difficultyGrade、seq、attemptNo、submittedAt。
 * 必填：id、sessionId、questionVersionId、answer、correct、score、maxScore、correctAnswer、explanation、wrongItemId、createdAt；其余字段按契约可选，具体可空性见类型。
 */
export type PracticeAttempt = { "id": string; "sessionId": string; "questionVersionId": string; "answer": Answer; "correct": boolean; "score": number; "maxScore": number; "correctAnswer": Answer; "explanation": Explanation; "wrongItemId": (string) | (null); "createdAt": string; "durationMs"?: (number) | (null); "changed"?: (boolean) | (null); "knowledgeId"?: (string) | (null); "subjectId"?: (string) | (null); "knowledgeVersion"?: (number) | (null); "difficultyGrade"?: ("easy" | "medium" | "hard") | (null); "seq"?: (number) | (null); "attemptNo"?: (number) | (null); "submittedAt"?: (string) | (null) };
/**
 * WrongItem：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、question、attemptCount、lastAttemptAt、mastered、knowledgeId、version。
 * 必填：id、question、attemptCount、lastAttemptAt、mastered、knowledgeId、version；其余字段按契约可选，具体可空性见类型。
 */
export type WrongItem = { "id": string; "question": Question; "attemptCount": number; "lastAttemptAt": string; "mastered": boolean; "knowledgeId": string; "version": number };
/**
 * KnowledgeProgress：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：subjectId、timeRange、items、algorithmVersion。
 * 必填：subjectId、timeRange、items、algorithmVersion；其余字段按契约可选，具体可空性见类型。
 */
export type KnowledgeProgress = { "subjectId": string; "timeRange": "week" | "month" | "all"; "items": ({ "knowledgeId": string; "attemptCount": number; "correctCount": number; "mastery": (number) | (null) })[]; "algorithmVersion": string };
/**
 * PlanTask：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、subjectId、knowledgeId、scheduledDate、minutes、content、status、completedAt、version。
 * 必填：id、subjectId、knowledgeId、scheduledDate、minutes、content、status、completedAt、version；其余字段按契约可选，具体可空性见类型。
 */
export type PlanTask = { "id": string; "subjectId": string; "knowledgeId": (string) | (null); "scheduledDate": string; "minutes": number; "content": string; "status": "pending" | "completed" | "overdue"; "completedAt": (string) | (null); "version": number };
/**
 * Plan：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、status、targetDate、dailyMinutes、profileVersion、tasks、view、viewDate、version、createdAt。
 * 必填：id、status、targetDate、dailyMinutes、profileVersion、tasks、view、viewDate、version、createdAt；其余字段按契约可选，具体可空性见类型。
 */
export type Plan = { "id": string; "status": "draft" | "active" | "superseded"; "targetDate": string; "dailyMinutes": number; "profileVersion": number; "tasks": (PlanTask)[]; "view": "day" | "week" | "month"; "viewDate": string; "version": number; "createdAt": string };
/**
 * PlanGenerated：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：kind、plan、reason、sources、modelVersion。
 * 必填：kind、plan、reason、sources、modelVersion；其余字段按契约可选，具体可空性见类型。
 */
export type PlanGenerated = { "kind": "plan"; "plan": Plan; "reason": string; "sources": (Source)[]; "modelVersion": string };
/**
 * PlanProgress：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：planId、timeRange、plannedMinutes、completedMinutes、plannedTasks、completedTasks、completionRate、version。
 * 必填：planId、timeRange、plannedMinutes、completedMinutes、plannedTasks、completedTasks、completionRate、version；其余字段按契约可选，具体可空性见类型。
 */
export type PlanProgress = { "planId": string; "timeRange": "week" | "month" | "all"; "plannedMinutes": number; "completedMinutes": number; "plannedTasks": number; "completedTasks": number; "completionRate": (number) | (null); "version": number };
/**
 * Paper：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、versionId、title、subject、examType、year、durationMinutes、maxScore、questionCount、sources。
 * 必填：id、versionId、title、subject、examType、year、durationMinutes、maxScore、questionCount、sources；其余字段按契约可选，具体可空性见类型。
 */
export type Paper = { "id": string; "versionId": string; "title": string; "subject": "politics" | "english" | "math"; "examType": string; "year": number; "durationMinutes": number; "maxScore": number; "questionCount": number; "sources": (Source)[] };
/**
 * SavedAnswer：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：questionId、answer、version、savedAt、knowledgeId、subjectId、knowledgeVersion、difficultyGrade、questionVersionId、status、correct、score、maxScore、durationMs。
 * 必填：questionId、answer、version、savedAt；其余字段按契约可选，具体可空性见类型。
 */
export type SavedAnswer = { "questionId": string; "answer": (Answer) | (null); "version": number; "savedAt": (string) | (null); "knowledgeId"?: (string) | (null); "subjectId"?: (string) | (null); "knowledgeVersion"?: (number) | (null); "difficultyGrade"?: ("easy" | "medium" | "hard") | (null); "questionVersionId"?: (string) | (null); "status"?: ("answered" | "skipped" | "unanswered") | (null); "correct"?: (boolean) | (null); "score"?: (number) | (null); "maxScore"?: (number) | (null); "durationMs"?: (number) | (null) };
/**
 * ExamSession：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、paperVersionId、status、startedAt、deadlineAt、serverTime、questions、answers、version、submittedAt。
 * 必填：id、paperVersionId、status、startedAt、deadlineAt、serverTime、questions、answers、version；其余字段按契约可选，具体可空性见类型。
 */
export type ExamSession = { "id": string; "paperVersionId": string; "status": "in_progress" | "submitted"; "startedAt": string; "deadlineAt": string; "serverTime": string; "questions": (Question)[]; "answers": (SavedAnswer)[]; "version": number; "submittedAt"?: (string) | (null) };
/**
 * Submission：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：submissionId、sessionId、jobId、status、scoringStatus、submittedAt、serverTime、resultUrl。
 * 必填：submissionId、sessionId、jobId、status、scoringStatus、submittedAt、serverTime、resultUrl；其余字段按契约可选，具体可空性见类型。
 */
export type Submission = { "submissionId": string; "sessionId": string; "jobId": string; "status": "queued" | "running" | "completed" | "failed_retryable" | "failed"; "scoringStatus": "queued" | "running" | "completed" | "failed_retryable" | "failed"; "submittedAt": string; "serverTime": string; "resultUrl": string };
/**
 * ScoreDimension：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：name、score、maxScore、feedback。
 * 必填：name、score、maxScore、feedback；其余字段按契约可选，具体可空性见类型。
 */
export type ScoreDimension = { "name": string; "score": number; "maxScore": number; "feedback": string };
/**
 * ExamResult：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：kind、sessionId、paperVersionId、scoringStatus、objectiveScore、subjectiveEstimate、totalScore、maxScore、dimensions、weakSubjectIds、rubricVersion、modelVersion、scoreSnapshotId、version、scoredAt。
 * 必填：kind、sessionId、paperVersionId、scoringStatus、objectiveScore、subjectiveEstimate、totalScore、maxScore、dimensions、weakSubjectIds、rubricVersion、modelVersion、scoreSnapshotId、version；其余字段按契约可选，具体可空性见类型。
 */
export type ExamResult = { "kind": "examScore"; "sessionId": string; "paperVersionId": string; "scoringStatus": "queued" | "running" | "completed" | "failed_retryable" | "failed"; "objectiveScore": (number) | (null); "subjectiveEstimate": (number) | (null); "totalScore": (number) | (null); "maxScore": number; "dimensions": (ExamScoreDimension)[]; "weakSubjectIds": (string)[]; "rubricVersion": string; "modelVersion": (string) | (null); "scoreSnapshotId": (string) | (null); "version": number; "scoredAt"?: (string) | (null) };
/**
 * RankingEntry：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：rank、anonymousName、score、submittedAt。
 * 必填：rank、anonymousName、score、submittedAt；其余字段按契约可选，具体可空性见类型。
 */
export type RankingEntry = { "rank": number; "anonymousName": string; "score": number; "submittedAt": string };
/**
 * Ranking：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：paperVersionId、sampleCount、myRank、items、page、pageSize、total。
 * 必填：paperVersionId、sampleCount、myRank、items、page、pageSize、total；其余字段按契约可选，具体可空性见类型。
 */
export type Ranking = { "paperVersionId": string; "sampleCount": number; "myRank": (number) | (null); "items": (RankingEntry)[]; "page": number; "pageSize": number; "total": number };
/**
 * ScoreEstimate：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：kind、estimatedScore、lowerBound、upperBound、strategy、scoreSnapshotIds、methodVersion、sources、modelVersion。
 * 必填：kind、estimatedScore、lowerBound、upperBound、strategy、scoreSnapshotIds、methodVersion、sources、modelVersion；其余字段按契约可选，具体可空性见类型。
 */
export type ScoreEstimate = { "kind": "scoreEstimate"; "estimatedScore": number; "lowerBound": number; "upperBound": number; "strategy": (string)[]; "scoreSnapshotIds": (string)[]; "methodVersion": string; "sources": (Source)[]; "modelVersion": string };
/**
 * InterviewQuestion：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、text、audioFileId。
 * 必填：id、text、audioFileId；其余字段按契约可选，具体可空性见类型。
 */
export type InterviewQuestion = { "id": string; "text": string; "audioFileId": (string) | (null) };
/**
 * Interview：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、programId、mode、language、duration、status、firstQuestion、version、createdAt。
 * 必填：id、programId、mode、language、duration、status、firstQuestion、version、createdAt；其余字段按契约可选，具体可空性见类型。
 */
export type Interview = { "id": string; "programId": string; "mode": "professional" | "english" | "pressure"; "language": "zh-CN" | "en-US"; "duration": number; "status": "in_progress" | "finished"; "firstQuestion": InterviewQuestion; "version": number; "createdAt": string };
/**
 * InterviewTurnInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 */
export type InterviewTurnInput = ({ "text": string; "requestId": string }) | ({ "audioFileId": string; "requestId": string });
/**
 * InterviewTurn：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：kind、id、interviewId、transcript、followup、dimensions、suggestions、modelVersion。
 * 必填：kind、id、interviewId、transcript、followup、dimensions、suggestions、modelVersion；其余字段按契约可选，具体可空性见类型。
 */
export type InterviewTurn = { "kind": "interviewTurn"; "id": string; "interviewId": string; "transcript": string; "followup": InterviewQuestion; "dimensions": (ScoreDimension)[]; "suggestions": (string)[]; "modelVersion": string };
/**
 * InterviewReport：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：kind、interviewId、status、turns、dimensions、summary、englishSuggestions、rubricVersion、version。
 * 必填：kind、interviewId、status、turns、dimensions、summary、englishSuggestions、rubricVersion、version；其余字段按契约可选，具体可空性见类型。
 */
export type InterviewReport = { "kind": "interviewReport"; "interviewId": string; "status": "queued" | "running" | "completed" | "failed_retryable" | "failed"; "turns": (InterviewTurn)[]; "dimensions": (ScoreDimension)[]; "summary": (string) | (null); "englishSuggestions": (string)[]; "rubricVersion": string; "version": number };
/**
 * IntroductionReview：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：kind、original、revised、language、dimensions、suggestions、modelVersion。
 * 必填：kind、original、revised、language、dimensions、suggestions、modelVersion；其余字段按契约可选，具体可空性见类型。
 */
export type IntroductionReview = { "kind": "introductionReview"; "original": string; "revised": string; "language": "zh-CN" | "en-US"; "dimensions": (ScoreDimension)[]; "suggestions": (string)[]; "modelVersion": string };
/**
 * InterviewGuidance：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：type、programId、title、content、sources。
 * 必填：type、programId、title、content、sources；其余字段按契约可选，具体可空性见类型。
 */
export type InterviewGuidance = { "type": "etiquette" | "process"; "programId": string; "title": string; "content": string; "sources": (Source)[] };
/**
 * StudyEvent：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：eventId、type、startAt、endAt、taskId、focusSelfReport。
 * 必填：eventId、type、startAt、endAt、taskId、focusSelfReport；其余字段按契约可选，具体可空性见类型。
 */
export type StudyEvent = { "eventId": string; "type": "reading" | "practice" | "qa" | "mockExam" | "interview"; "startAt": string; "endAt": string; "taskId": (string) | (null); "focusSelfReport": (number) | (null) };
/**
 * StudyEventSaved：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、event、effectiveMinutes、createdAt。
 * 必填：id、event、effectiveMinutes、createdAt；其余字段按契约可选，具体可空性见类型。
 */
export type StudyEventSaved = { "id": string; "event": StudyEvent; "effectiveMinutes": number; "createdAt": string };
/**
 * Dashboard：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：from、to、timezone、studyMinutes、focus、correctRate、attemptCount、curve、algorithmVersion。
 * 必填：from、to、timezone、studyMinutes、focus、correctRate、attemptCount、curve、algorithmVersion；其余字段按契约可选，具体可空性见类型。
 */
export type Dashboard = { "from": string; "to": string; "timezone": "Asia/Shanghai"; "studyMinutes": number; "focus": (number) | (null); "correctRate": (number) | (null); "attemptCount": number; "curve": ({ "date": string; "studyMinutes": number; "correctRate": (number) | (null); "attemptCount": number })[]; "algorithmVersion": string };
/**
 * WeaknessRadar：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：subjectId、from、to、items、algorithmVersion。
 * 必填：subjectId、from、to、items、algorithmVersion；其余字段按契约可选，具体可空性见类型。
 */
export type WeaknessRadar = { "subjectId": string; "from": string; "to": string; "items": ({ "knowledgeId": string; "name": string; "mastery": (number) | (null); "sampleCount": number })[]; "algorithmVersion": string };
/**
 * WeeklyReport：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：weekStart、timezone、status、studyMinutes、correctRate、summary、suggestions、algorithmVersion、generatedAt。
 * 必填：weekStart、timezone、status、studyMinutes、correctRate、summary、suggestions、algorithmVersion、generatedAt；其余字段按契约可选，具体可空性见类型。
 */
export type WeeklyReport = { "weekStart": string; "timezone": "Asia/Shanghai"; "status": "pending" | "completed" | "failed_retryable"; "studyMinutes": number; "correctRate": (number) | (null); "summary": (string) | (null); "suggestions": (string)[]; "algorithmVersion": string; "generatedAt": (string) | (null) };
/**
 * Notice：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、title、content、programId、region、year、category、publishedAt、sources、version。
 * 必填：id、title、content、programId、region、year、category、publishedAt、sources、version；其余字段按契约可选，具体可空性见类型。
 */
export type Notice = { "id": string; "title": string; "content": string; "programId": (string) | (null); "region": (string) | (null); "year": number; "category": "policy" | "schoolNotice" | "registration" | "confirmation" | "admissionTicket" | "exam"; "publishedAt": string; "sources": (Source)[]; "version": number };
/**
 * NoticeChanges：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：noticeId、fromVersion、toVersion、changes、sources。
 * 必填：noticeId、fromVersion、toVersion、changes、sources；其余字段按契约可选，具体可空性见类型。
 */
export type NoticeChanges = { "noticeId": string; "fromVersion": number; "toVersion": number; "changes": ({ "field": "title" | "content" | "publishedAt" | "sources"; "before": (string) | (null); "after": (string) | (null) })[]; "sources": (Source)[] };
/**
 * NewsFollows：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：programIds、region、year、version。
 * 必填：programIds、region、year、version；其余字段按契约可选，具体可空性见类型。
 */
export type NewsFollows = { "programIds": (string)[]; "region": (string) | (null); "year": number; "version": number };
/**
 * Milestone：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、type、year、region、programId、startsAt、endsAt、verified、sources、version。
 * 必填：id、type、year、region、programId、startsAt、endsAt、verified、sources、version；其余字段按契约可选，具体可空性见类型。
 */
export type Milestone = { "id": string; "type": "registration" | "confirmation" | "admissionTicket" | "exam"; "year": number; "region": (string) | (null); "programId": (string) | (null); "startsAt": (string) | (null); "endsAt": (string) | (null); "verified": boolean; "sources": (Source)[]; "version": number };
/**
 * Notification：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、eventId、type、title、content、resourceId、read、readAt、createdAt、version。
 * 必填：id、eventId、type、title、content、resourceId、read、readAt、createdAt、version；其余字段按契约可选，具体可空性见类型。
 */
export type Notification = { "id": string; "eventId": string; "type": "policy.updated" | "task.reminder" | "exam.scored" | "teaching.task.assigned"; "title": string; "content": string; "resourceId": string; "read": boolean; "readAt": (string) | (null); "createdAt": string; "version": number };
/**
 * FieldError：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：field、reason。
 * 必填：field、reason；其余字段按契约可选，具体可空性见类型。
 */
export type FieldError = { "field": string; "reason": string };
/**
 * JobError：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：code、message、retryable。
 * 必填：code、message、retryable；其余字段按契约可选，具体可空性见类型。
 */
export type JobError = { "code": "DEPENDENCY_UNAVAILABLE" | "PROVIDER_TIMEOUT" | "VALIDATION_FAILED" | "INTERNAL_ERROR"; "message": string; "retryable": boolean };
/**
 * JobResult：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 */
export type JobResult = (AvatarInteraction) | (SchoolEvaluation) | (Explanation) | (StudyFeedback) | (Prediction) | (Recognition) | (QaResult) | (PlanGenerated) | (ExamResult) | (ScoreEstimate) | (InterviewTurn) | (InterviewReport) | (IntroductionReview);
/**
 * Job：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、kind、status、version、progress、resourceId、resultUrl、result、error、createdAt、updatedAt。
 * 必填：id、kind、status、version、progress、resourceId、resultUrl、result、error、createdAt、updatedAt；其余字段按契约可选，具体可空性见类型。
 */
export type Job = { "id": string; "kind": "avatarInteraction" | "schoolEvaluation" | "explanation" | "studyFeedback" | "prediction" | "recognition" | "qa" | "plan" | "examScore" | "scoreEstimate" | "interviewTurn" | "interviewReport" | "introductionReview"; "status": "queued" | "running" | "completed" | "failed_retryable" | "failed" | "cancelled"; "version": number; "progress": number; "resourceId": (string) | (null); "resultUrl": string; "result": (JobResult) | (null); "error": (JobError) | (null); "createdAt": string; "updatedAt": string };
/**
 * Accepted：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：jobId、status、resultUrl、resourceId。
 * 必填：jobId、status、resultUrl、resourceId；其余字段按契约可选，具体可空性见类型。
 */
export type Accepted = { "jobId": string; "status": "queued"; "resultUrl": string; "resourceId": (string) | (null) };
/**
 * MessageAccepted：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：jobId、messageId、status、resultUrl、contextVersion。
 * 必填：jobId、messageId、status、resultUrl、contextVersion；其余字段按契约可选，具体可空性见类型。
 */
export type MessageAccepted = { "jobId": string; "messageId": string; "status": "queued"; "resultUrl": string; "contextVersion": number };
/**
 * EventAiDelta：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：eventId、type、resourceId、version、occurredAt、data。
 * 必填：eventId、type、resourceId、version、occurredAt、data；其余字段按契约可选，具体可空性见类型。
 */
export type EventAiDelta = { "eventId": string; "type": "ai.delta"; "resourceId": string; "version": number; "occurredAt": string; "data": { "jobId": string; "messageId": (string) | (null); "sequence": number; "text": string } };
/**
 * EventAiCompleted：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：eventId、type、resourceId、version、occurredAt、data。
 * 必填：eventId、type、resourceId、version、occurredAt、data；其余字段按契约可选，具体可空性见类型。
 */
export type EventAiCompleted = { "eventId": string; "type": "ai.completed"; "resourceId": string; "version": number; "occurredAt": string; "data": { "jobId": string; "messageId": (string) | (null); "resultUrl": string } };
/**
 * EventJobFailed：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：eventId、type、resourceId、version、occurredAt、data。
 * 必填：eventId、type、resourceId、version、occurredAt、data；其余字段按契约可选，具体可空性见类型。
 */
export type EventJobFailed = { "eventId": string; "type": "job.failed"; "resourceId": string; "version": number; "occurredAt": string; "data": { "jobId": string; "error": JobError } };
/**
 * EventTaskReminder：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：eventId、type、resourceId、version、occurredAt、data。
 * 必填：eventId、type、resourceId、version、occurredAt、data；其余字段按契约可选，具体可空性见类型。
 */
export type EventTaskReminder = { "eventId": string; "type": "task.reminder"; "resourceId": string; "version": number; "occurredAt": string; "data": { "planId": string; "taskId": string; "scheduledDate": string; "message": string } };
/**
 * EventExamScored：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：eventId、type、resourceId、version、occurredAt、data。
 * 必填：eventId、type、resourceId、version、occurredAt、data；其余字段按契约可选，具体可空性见类型。
 */
export type EventExamScored = { "eventId": string; "type": "exam.scored"; "resourceId": string; "version": number; "occurredAt": string; "data": { "sessionId": string; "scoreSnapshotId": string; "resultUrl": string } };
/**
 * EventPolicyUpdated：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：eventId、type、resourceId、version、occurredAt、data。
 * 必填：eventId、type、resourceId、version、occurredAt、data；其余字段按契约可选，具体可空性见类型。
 */
export type EventPolicyUpdated = { "eventId": string; "type": "policy.updated"; "resourceId": string; "version": number; "occurredAt": string; "data": { "noticeId": string; "notificationId": string; "noticeVersion": number } };
/**
 * EventPayload：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 */
export type EventPayload = (EventAiDelta) | (EventAiCompleted) | (EventJobFailed) | (EventTaskReminder) | (EventExamScored) | (EventPolicyUpdated) | (EventTeachingTaskAssigned);
/**
 * Error400：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId、details。
 * 必填：code、message、data、traceId、details；其余字段按契约可选，具体可空性见类型。
 */
export type Error400 = { "code": "INVALID_REQUEST"; "message": string; "data": null; "traceId": string; "details": (FieldError)[] };
/**
 * Error401：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId、details。
 * 必填：code、message、data、traceId、details；其余字段按契约可选，具体可空性见类型。
 */
export type Error401 = { "code": "UNAUTHENTICATED" | "INVALID_CREDENTIALS"; "message": string; "data": null; "traceId": string; "details": (FieldError)[] };
/**
 * Error403：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId、details。
 * 必填：code、message、data、traceId、details；其余字段按契约可选，具体可空性见类型。
 */
export type Error403 = { "code": "FORBIDDEN" | "CSRF_REJECTED" | "ROLE_NOT_ASSIGNED"; "message": string; "data": null; "traceId": string; "details": (FieldError)[] };
/**
 * Error404：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId、details。
 * 必填：code、message、data、traceId、details；其余字段按契约可选，具体可空性见类型。
 */
export type Error404 = { "code": "RESOURCE_NOT_FOUND"; "message": string; "data": null; "traceId": string; "details": (FieldError)[] };
/**
 * Error409：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId、details。
 * 必填：code、message、data、traceId、details；其余字段按契约可选，具体可空性见类型。
 */
export type Error409 = { "code": "VERSION_CONFLICT" | "INVALID_STATE" | "IDEMPOTENCY_MISMATCH" | "PLAN_NOT_DRAFT" | "EXAM_CLOSED" | "ACCOUNT_EXISTS"; "message": string; "data": null; "traceId": string; "details": (FieldError)[] };
/**
 * Error422：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId、details。
 * 必填：code、message、data、traceId、details；其余字段按契约可选，具体可空性见类型。
 */
export type Error422 = { "code": "VALIDATION_FAILED" | "INSUFFICIENT_INPUT"; "message": string; "data": null; "traceId": string; "details": (FieldError)[] };
/**
 * Error429：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId、details。
 * 必填：code、message、data、traceId、details；其余字段按契约可选，具体可空性见类型。
 */
export type Error429 = { "code": "RATE_LIMITED"; "message": string; "data": null; "traceId": string; "details": (FieldError)[] };
/**
 * Error500：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId、details。
 * 必填：code、message、data、traceId、details；其余字段按契约可选，具体可空性见类型。
 */
export type Error500 = { "code": "INTERNAL_ERROR"; "message": string; "data": null; "traceId": string; "details": (FieldError)[] };
/**
 * Error503：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId、details。
 * 必填：code、message、data、traceId、details；其余字段按契约可选，具体可空性见类型。
 */
export type Error503 = { "code": "DEPENDENCY_UNAVAILABLE"; "message": string; "data": null; "traceId": string; "details": (FieldError)[] };
/**
 * Error504：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId、details。
 * 必填：code、message、data、traceId、details；其余字段按契约可选，具体可空性见类型。
 */
export type Error504 = { "code": "PROVIDER_TIMEOUT"; "message": string; "data": null; "traceId": string; "details": (FieldError)[] };
/**
 * Response001：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response001 = { "code": "OK"; "message": string; "data": Csrf; "traceId": string };
/**
 * Response002：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response002 = { "code": "OK"; "message": string; "data": CurrentUser; "traceId": string };
/**
 * Response004：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response004 = { "code": "OK"; "message": string; "data": Profile; "traceId": string };
/**
 * Response005：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response005 = { "code": "OK"; "message": string; "data": Profile; "traceId": string };
/**
 * Response006：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response006 = { "code": "OK"; "message": string; "data": File; "traceId": string };
/**
 * Response007：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response007 = { "code": "OK"; "message": string; "data": File; "traceId": string };
/**
 * Response009：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response009 = { "code": "OK"; "message": string; "data": Job; "traceId": string };
/**
 * Response010：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response010 = { "code": "OK"; "message": string; "data": EventPayload; "traceId": string };
/**
 * AvatarAssets：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items。
 * 必填：items；其余字段按契约可选，具体可空性见类型。
 */
export type AvatarAssets = { "items": (AvatarAsset)[] };
/**
 * Response011：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response011 = { "code": "OK"; "message": string; "data": AvatarAssets; "traceId": string };
/**
 * Response012：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response012 = { "code": "OK"; "message": string; "data": AvatarPreferences; "traceId": string };
/**
 * Response013：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response013 = { "code": "OK"; "message": string; "data": AvatarPreferences; "traceId": string };
/**
 * Response014：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response014 = { "code": "OK"; "message": string; "data": Accepted; "traceId": string };
/**
 * CheckinInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：localDate。
 * 必填：localDate；其余字段按契约可选，具体可空性见类型。
 */
export type CheckinInput = { "localDate": string };
/**
 * Response015：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response015 = { "code": "OK"; "message": string; "data": Checkin; "traceId": string };
/**
 * Response016：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response016 = { "code": "OK"; "message": string; "data": Supervision; "traceId": string };
/**
 * Response017：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response017 = { "code": "OK"; "message": string; "data": ReminderPreferences; "traceId": string };
/**
 * Response018：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response018 = { "code": "OK"; "message": string; "data": ReminderPreferences; "traceId": string };
/**
 * ProgramPage：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items、page、pageSize、total。
 * 必填：items、page、pageSize、total；其余字段按契约可选，具体可空性见类型。
 */
export type ProgramPage = { "items": (Program)[]; "page": number; "pageSize": number; "total": number };
/**
 * Response019：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response019 = { "code": "OK"; "message": string; "data": ProgramPage; "traceId": string };
/**
 * ProgramRecommendations：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items、page、pageSize、total、year、message、tierCounts。
 * 必填：items；其余字段按契约可选，具体可空性见类型。
 */
export type ProgramRecommendations = { "items": (ProgramRecommendation)[]; "page"?: number; "pageSize"?: number; "total"?: number; "year"?: number; "message"?: string; "tierCounts"?: { "reach": number; "match": number; "safety": number; "highRisk": number; "pending": number } };
/**
 * Response020：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response020 = { "code": "OK"; "message": string; "data": ProgramRecommendations; "traceId": string };
/**
 * Response021：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response021 = { "code": "OK"; "message": string; "data": ProgramFacts; "traceId": string };
/**
 * ComparisonInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：programIds、year、undergraduateMajor、estimatedScore、difficulty、scoreScale。
 * 必填：programIds、year；其余字段按契约可选，具体可空性见类型。
 */
export type ComparisonInput = { "programIds": (string)[]; "year": number; "undergraduateMajor"?: string; "estimatedScore"?: number; "difficulty"?: "easy" | "medium" | "hard"; "scoreScale"?: 300 | 500 };
/**
 * Response022：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response022 = { "code": "OK"; "message": string; "data": ProgramComparison; "traceId": string };
/**
 * EvaluationInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：programId、estimatedScore、profileVersion。
 * 必填：programId、estimatedScore、profileVersion；其余字段按契约可选，具体可空性见类型。
 */
export type EvaluationInput = { "programId": string; "estimatedScore": number; "profileVersion": number };
/**
 * Response023：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response023 = { "code": "OK"; "message": string; "data": Accepted; "traceId": string };
/**
 * Response024：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response024 = { "code": "OK"; "message": string; "data": SchoolEvaluation; "traceId": string };
/**
 * Response025：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response025 = { "code": "OK"; "message": string; "data": KnowledgeTree; "traceId": string };
/**
 * PublicExplanationInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：knowledgeId、level、version。
 * 必填：knowledgeId、level、version；其余字段按契约可选，具体可空性见类型。
 */
export type PublicExplanationInput = { "knowledgeId": string; "level": "basic" | "standard" | "advanced"; "version": number };
/**
 * Response026：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response026 = { "code": "OK"; "message": string; "data": Accepted; "traceId": string };
/**
 * ExamPoints：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items。
 * 必填：items；其余字段按契约可选，具体可空性见类型。
 */
export type ExamPoints = { "items": (ExamPoint)[] };
/**
 * Response027：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response027 = { "code": "OK"; "message": string; "data": ExamPoints; "traceId": string };
/**
 * EnglishTaskInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：type、content。
 * 必填：type、content；其余字段按契约可选，具体可空性见类型。
 */
export type EnglishTaskInput = { "type": "vocabulary" | "sentence" | "composition"; "content": string };
/**
 * Response028：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response028 = { "code": "OK"; "message": string; "data": Accepted; "traceId": string };
/**
 * PoliticsTaskInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：type、year、content。
 * 必填：type、year；其余字段按契约可选，具体可空性见类型。
 */
export type PoliticsTaskInput = { "type": "syllabus" | "prediction" | "recitation" | "currentAffairs"; "year": number; "content"?: string };
/**
 * Response029：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response029 = { "code": "OK"; "message": string; "data": Accepted; "traceId": string };
/**
 * MathTaskInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：type、content。
 * 必填：type、content；其余字段按契约可选，具体可空性见类型。
 */
export type MathTaskInput = { "type": "derivation" | "classification" | "guidance"; "content": string };
/**
 * Response030：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response030 = { "code": "OK"; "message": string; "data": Accepted; "traceId": string };
/**
 * Subjects：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items。
 * 必填：items；其余字段按契约可选，具体可空性见类型。
 */
export type Subjects = { "items": (Subject)[] };
/**
 * Response031：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response031 = { "code": "OK"; "message": string; "data": Subjects; "traceId": string };
/**
 * Response032：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response032 = { "code": "OK"; "message": string; "data": KnowledgeTree; "traceId": string };
/**
 * BookExplanationInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：bookId、edition、chapterId、question。
 * 必填：bookId、edition、chapterId、question；其余字段按契约可选，具体可空性见类型。
 */
export type BookExplanationInput = { "bookId": string; "edition": string; "chapterId": string; "question": string };
/**
 * Response033：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response033 = { "code": "OK"; "message": string; "data": Accepted; "traceId": string };
/**
 * PastQuestionPage：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items、page、pageSize、total。
 * 必填：items、page、pageSize、total；其余字段按契约可选，具体可空性见类型。
 */
export type PastQuestionPage = { "items": (Question)[]; "page": number; "pageSize": number; "total": number };
/**
 * Response034：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response034 = { "code": "OK"; "message": string; "data": PastQuestionPage; "traceId": string };
/**
 * ProfessionalExplanationInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：questionVersionId、level。
 * 必填：questionVersionId、level；其余字段按契约可选，具体可空性见类型。
 */
export type ProfessionalExplanationInput = { "questionVersionId": string; "level": "basic" | "standard" | "advanced" };
/**
 * Response035：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response035 = { "code": "OK"; "message": string; "data": Accepted; "traceId": string };
/**
 * PredictionInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：subjectId、targetYear、historyRange。
 * 必填：subjectId、targetYear、historyRange；其余字段按契约可选，具体可空性见类型。
 */
export type PredictionInput = { "subjectId": string; "targetYear": number; "historyRange": { "fromYear": number; "toYear": number } };
/**
 * Response036：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response036 = { "code": "OK"; "message": string; "data": Accepted; "traceId": string };
/**
 * ConversationInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：subjectId。
 * 必填：subjectId；其余字段按契约可选，具体可空性见类型。
 */
export type ConversationInput = { "subjectId": string };
/**
 * Response037：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response037 = { "code": "OK"; "message": string; "data": Conversation; "traceId": string };
/**
 * RecognitionInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：fileId、subjectId。
 * 必填：fileId、subjectId；其余字段按契约可选，具体可空性见类型。
 */
export type RecognitionInput = { "fileId": string; "subjectId": string };
/**
 * Response038：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response038 = { "code": "OK"; "message": string; "data": Accepted; "traceId": string };
/**
 * Response039：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response039 = { "code": "OK"; "message": string; "data": MessageAccepted; "traceId": string };
/**
 * MessagePage：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items、page、pageSize、total。
 * 必填：items、page、pageSize、total；其余字段按契约可选，具体可空性见类型。
 */
export type MessagePage = { "items": (QaMessage)[]; "page": number; "pageSize": number; "total": number };
/**
 * Response040：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response040 = { "code": "OK"; "message": string; "data": MessagePage; "traceId": string };
/**
 * Response041：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response041 = { "code": "OK"; "message": string; "data": QaMessage; "traceId": string };
/**
 * CancelMessageInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：version。
 * 必填：version；其余字段按契约可选，具体可空性见类型。
 */
export type CancelMessageInput = { "version": number };
/**
 * Response042：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response042 = { "code": "OK"; "message": string; "data": QaMessage; "traceId": string };
/**
 * PracticeSessionInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：type、subjectId、knowledgeId、difficulty。
 * 必填：type、subjectId、knowledgeId、difficulty；其余字段按契约可选，具体可空性见类型。
 */
export type PracticeSessionInput = { "type": "daily" | "weekly" | "special"; "subjectId": string; "knowledgeId": (string) | (null); "difficulty": "easy" | "medium" | "hard" };
/**
 * Response043：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response043 = { "code": "OK"; "message": string; "data": PracticeSession; "traceId": string };
/**
 * Response044：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response044 = { "code": "OK"; "message": string; "data": PracticeSession; "traceId": string };
/**
 * PracticeAttemptInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：questionVersionId、answer、requestId、durationMs、changed。
 * 必填：questionVersionId、answer、requestId；其余字段按契约可选，具体可空性见类型。
 */
export type PracticeAttemptInput = { "questionVersionId": string; "answer": Answer; "requestId": string; "durationMs"?: (number) | (null); "changed"?: (boolean) | (null) };
/**
 * Response045：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response045 = { "code": "OK"; "message": string; "data": PracticeAttempt; "traceId": string };
/**
 * WrongItemPage：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items、page、pageSize、total。
 * 必填：items、page、pageSize、total；其余字段按契约可选，具体可空性见类型。
 */
export type WrongItemPage = { "items": (WrongItem)[]; "page": number; "pageSize": number; "total": number };
/**
 * Response046：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response046 = { "code": "OK"; "message": string; "data": WrongItemPage; "traceId": string };
/**
 * AttemptPage：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items、page、pageSize、total。
 * 必填：items、page、pageSize、total；其余字段按契约可选，具体可空性见类型。
 */
export type AttemptPage = { "items": (PracticeAttempt)[]; "page": number; "pageSize": number; "total": number };
/**
 * Response047：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response047 = { "code": "OK"; "message": string; "data": AttemptPage; "traceId": string };
/**
 * SimilarQuestions：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items。
 * 必填：items；其余字段按契约可选，具体可空性见类型。
 */
export type SimilarQuestions = { "items": (Question)[] };
/**
 * Response048：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response048 = { "code": "OK"; "message": string; "data": SimilarQuestions; "traceId": string };
/**
 * Response049：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response049 = { "code": "OK"; "message": string; "data": KnowledgeProgress; "traceId": string };
/**
 * PlanInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：profileVersion、targetDate、dailyMinutes、baseline。
 * 必填：profileVersion、targetDate、dailyMinutes、baseline；其余字段按契约可选，具体可空性见类型。
 */
export type PlanInput = { "profileVersion": number; "targetDate": string; "dailyMinutes": number; "baseline": (Baseline)[] };
/**
 * Response050：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response050 = { "code": "OK"; "message": string; "data": Accepted; "traceId": string };
/**
 * Response051：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response051 = { "code": "OK"; "message": string; "data": Plan; "traceId": string };
/**
 * PlanTaskPatch：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：scheduledDate、minutes、content、version。
 * 必填：version；其余字段按契约可选，具体可空性见类型。
 */
export type PlanTaskPatch = { "scheduledDate"?: string; "minutes"?: number; "content"?: string; "version": number };
/**
 * Response052：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response052 = { "code": "OK"; "message": string; "data": PlanTask; "traceId": string };
/**
 * PlanConfirmInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：version。
 * 必填：version；其余字段按契约可选，具体可空性见类型。
 */
export type PlanConfirmInput = { "version": number };
/**
 * Response053：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response053 = { "code": "OK"; "message": string; "data": Plan; "traceId": string };
/**
 * PlanAdjustmentInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：reason、timeBudget、progressVersion。
 * 必填：reason、timeBudget、progressVersion；其余字段按契约可选，具体可空性见类型。
 */
export type PlanAdjustmentInput = { "reason": string; "timeBudget": number; "progressVersion": number };
/**
 * Response054：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response054 = { "code": "OK"; "message": string; "data": Accepted; "traceId": string };
/**
 * CompleteTaskInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：version、eventId。
 * 必填：version、eventId；其余字段按契约可选，具体可空性见类型。
 */
export type CompleteTaskInput = { "version": number; "eventId": string };
/**
 * Response055：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response055 = { "code": "OK"; "message": string; "data": PlanTask; "traceId": string };
/**
 * Response056：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response056 = { "code": "OK"; "message": string; "data": PlanProgress; "traceId": string };
/**
 * PaperPage：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items、page、pageSize、total。
 * 必填：items、page、pageSize、total；其余字段按契约可选，具体可空性见类型。
 */
export type PaperPage = { "items": (Paper)[]; "page": number; "pageSize": number; "total": number };
/**
 * Response057：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response057 = { "code": "OK"; "message": string; "data": PaperPage; "traceId": string };
/**
 * ExamStartInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：paperVersionId、requestId。
 * 必填：paperVersionId、requestId；其余字段按契约可选，具体可空性见类型。
 */
export type ExamStartInput = { "paperVersionId": string; "requestId": string };
/**
 * Response058：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response058 = { "code": "OK"; "message": string; "data": ExamSession; "traceId": string };
/**
 * Response059：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response059 = { "code": "OK"; "message": string; "data": ExamSession; "traceId": string };
/**
 * ExamAnswerInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：answer、version、requestId、durationMs、status。
 * 必填：answer、version、requestId；其余字段按契约可选，具体可空性见类型。
 */
export type ExamAnswerInput = { "answer": (Answer) | (null); "version": number; "requestId": string; "durationMs"?: (number) | (null); "status"?: ("answered" | "skipped") | (null) };
/**
 * Response060：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response060 = { "code": "OK"; "message": string; "data": SavedAnswer; "traceId": string };
/**
 * ExamSubmitInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：version。
 * 必填：version；其余字段按契约可选，具体可空性见类型。
 */
export type ExamSubmitInput = { "version": number };
/**
 * Response061：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response061 = { "code": "OK"; "message": string; "data": Submission; "traceId": string };
/**
 * Response062：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response062 = { "code": "OK"; "message": string; "data": ExamResult; "traceId": string };
/**
 * Response063：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response063 = { "code": "OK"; "message": string; "data": Ranking; "traceId": string };
/**
 * ScoreEstimateInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：scoreSnapshotIds、profileVersion。
 * 必填：scoreSnapshotIds、profileVersion；其余字段按契约可选，具体可空性见类型。
 */
export type ScoreEstimateInput = { "scoreSnapshotIds": (string)[]; "profileVersion": number };
/**
 * Response064：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response064 = { "code": "OK"; "message": string; "data": Accepted; "traceId": string };
/**
 * InterviewInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：programId、mode、language、duration、consent。
 * 必填：programId、mode、language、duration、consent；其余字段按契约可选，具体可空性见类型。
 */
export type InterviewInput = { "programId": string; "mode": "professional" | "english" | "pressure"; "language": "zh-CN" | "en-US"; "duration": number; "consent": true };
/**
 * Response065：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response065 = { "code": "OK"; "message": string; "data": Interview; "traceId": string };
/**
 * Response066：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response066 = { "code": "OK"; "message": string; "data": Accepted; "traceId": string };
/**
 * InterviewFinishInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：version。
 * 必填：version；其余字段按契约可选，具体可空性见类型。
 */
export type InterviewFinishInput = { "version": number };
/**
 * Response067：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response067 = { "code": "OK"; "message": string; "data": Accepted; "traceId": string };
/**
 * Response068：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response068 = { "code": "OK"; "message": string; "data": InterviewReport; "traceId": string };
/**
 * IntroductionReviewInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：content、language、programId。
 * 必填：content、language、programId；其余字段按契约可选，具体可空性见类型。
 */
export type IntroductionReviewInput = { "content": string; "language": "zh-CN" | "en-US"; "programId": string };
/**
 * Response069：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response069 = { "code": "OK"; "message": string; "data": Accepted; "traceId": string };
/**
 * Response070：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response070 = { "code": "OK"; "message": string; "data": InterviewGuidance; "traceId": string };
/**
 * Response071：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response071 = { "code": "OK"; "message": string; "data": StudyEventSaved; "traceId": string };
/**
 * Response072：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response072 = { "code": "OK"; "message": string; "data": Dashboard; "traceId": string };
/**
 * Response073：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response073 = { "code": "OK"; "message": string; "data": WeaknessRadar; "traceId": string };
/**
 * Response074：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response074 = { "code": "OK"; "message": string; "data": WeeklyReport; "traceId": string };
/**
 * NoticePage：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items、page、pageSize、total。
 * 必填：items、page、pageSize、total；其余字段按契约可选，具体可空性见类型。
 */
export type NoticePage = { "items": (Notice)[]; "page": number; "pageSize": number; "total": number };
/**
 * Response075：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response075 = { "code": "OK"; "message": string; "data": NoticePage; "traceId": string };
/**
 * Response076：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response076 = { "code": "OK"; "message": string; "data": NoticeChanges; "traceId": string };
/**
 * Response077：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response077 = { "code": "OK"; "message": string; "data": NewsFollows; "traceId": string };
/**
 * Response078：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response078 = { "code": "OK"; "message": string; "data": NewsFollows; "traceId": string };
/**
 * Milestones：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items。
 * 必填：items；其余字段按契约可选，具体可空性见类型。
 */
export type Milestones = { "items": (Milestone)[] };
/**
 * Response079：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response079 = { "code": "OK"; "message": string; "data": Milestones; "traceId": string };
/**
 * NotificationPage：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items、page、pageSize、total。
 * 必填：items、page、pageSize、total；其余字段按契约可选，具体可空性见类型。
 */
export type NotificationPage = { "items": (Notification)[]; "page": number; "pageSize": number; "total": number };
/**
 * Response080：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response080 = { "code": "OK"; "message": string; "data": NotificationPage; "traceId": string };
/**
 * NotificationReadInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：version。
 * 必填：version；其余字段按契约可选，具体可空性见类型。
 */
export type NotificationReadInput = { "version": number };
/**
 * Response081：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response081 = { "code": "OK"; "message": string; "data": Notification; "traceId": string };
/**
 * AuthLoginInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：email、password。
 * 必填：email、password；其余字段按契约可选，具体可空性见类型。
 */
export type AuthLoginInput = { "email": string; "password": string };
/**
 * AuthRegisterInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：email、code、password、confirmPassword、displayName、acceptedTerms。
 * 必填：email、code、password、confirmPassword、displayName、acceptedTerms；其余字段按契约可选，具体可空性见类型。
 */
export type AuthRegisterInput = { "email": string; "code": string; "password": string; "confirmPassword": string; "displayName": string; "acceptedTerms": true };
/**
 * ChatAttachmentInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：file。
 * 必填：file；其余字段按契约可选，具体可空性见类型。
 */
export type ChatAttachmentInput = { "file": string };
/**
 * ChatAttachmentCreated：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id。
 * 必填：id；其余字段按契约可选，具体可空性见类型。
 */
export type ChatAttachmentCreated = { "id": string };
/**
 * AuthUserResponse：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type AuthUserResponse = { "code": "OK"; "message": string; "data": AuthIdentity; "traceId": string };
/**
 * ChatAttachmentResponse：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type ChatAttachmentResponse = { "code": "OK"; "message": string; "data": ChatAttachmentCreated; "traceId": string };
/**
 * AuthIdentity：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、email、displayName、activeRole、roles、permissions。
 * 必填：id、email、displayName、activeRole、roles、permissions；其余字段按契约可选，具体可空性见类型。
 */
export type AuthIdentity = { "id": string; "email": string; "displayName": string; "activeRole": "STUDENT" | "TEACHER" | "ADMIN"; "roles": ("STUDENT" | "TEACHER" | "ADMIN")[]; "permissions": (string)[] };
/**
 * TeachingTask：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、teacherId、studentId、title、description、deadline、status、version、createdAt、completedAt、classId、requiresSubmission、submission、publicationId。
 * 必填：id、teacherId、studentId、title、description、deadline、status、version、createdAt、completedAt；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingTask = { "id": string; "teacherId": string; "studentId": string; "title": string; "description": string; "deadline": string; "status": "pending" | "completed" | "cancelled" | "submitted" | "graded"; "version": number; "createdAt": string; "completedAt": string | null; "classId"?: string | null; "requiresSubmission"?: boolean; "submission"?: (TeachingSubmission) | (null); "publicationId"?: string };
/**
 * TeacherStudent：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、displayName、loginName。
 * 必填：id、displayName、loginName；其余字段按契约可选，具体可空性见类型。
 */
export type TeacherStudent = { "id": string; "displayName": string; "loginName": string };
/**
 * TeachingTeacher：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、displayName、connected。
 * 必填：id、displayName、connected；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingTeacher = { "id": string; "displayName": string; "connected": boolean };
/**
 * TeacherStudentList：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items。
 * 必填：items；其余字段按契约可选，具体可空性见类型。
 */
export type TeacherStudentList = { "items": (TeacherStudent)[] };
/**
 * TeachingTeacherList：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items。
 * 必填：items；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingTeacherList = { "items": (TeachingTeacher)[] };
/**
 * TeachingTaskList：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items。
 * 必填：items；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingTaskList = { "items": (TeachingTask)[] };
/**
 * TeacherConnection：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：teacherId、connected。
 * 必填：teacherId、connected；其余字段按契约可选，具体可空性见类型。
 */
export type TeacherConnection = { "teacherId": string; "connected": boolean };
/**
 * TeacherStudentSummary：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：studentId、statistics、planTaskCount、completedPlanTaskCount、examScores。
 * 必填：studentId、statistics、planTaskCount、completedPlanTaskCount、examScores；其余字段按契约可选，具体可空性见类型。
 */
export type TeacherStudentSummary = { "studentId": string; "statistics": Dashboard; "planTaskCount": number; "completedPlanTaskCount": number; "examScores": ({ "id": string; "totalScore": number | null })[] };
/**
 * TeachingTaskInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：studentId、title、description、deadline、requiresSubmission。
 * 必填：studentId、title、description、deadline；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingTaskInput = { "studentId": string; "title": string; "description": string; "deadline": string; "requiresSubmission"?: boolean };
/**
 * TeachingVersionInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：version。
 * 必填：version；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingVersionInput = { "version": number };
/**
 * op087Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op087Response = { "code": "OK"; "message": string; "data": TeacherStudentList; "traceId": string };
/**
 * op088Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op088Response = { "code": "OK"; "message": string; "data": TeacherStudentSummary; "traceId": string };
/**
 * op089Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op089Response = { "code": "OK"; "message": string; "data": TeachingTaskList; "traceId": string };
/**
 * op090Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op090Response = { "code": "OK"; "message": string; "data": TeachingTask; "traceId": string };
/**
 * op091Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op091Response = { "code": "OK"; "message": string; "data": TeachingTask; "traceId": string };
/**
 * op092Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op092Response = { "code": "OK"; "message": string; "data": TeachingTeacherList; "traceId": string };
/**
 * op093Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op093Response = { "code": "OK"; "message": string; "data": TeacherConnection; "traceId": string };
/**
 * op094Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op094Response = { "code": "OK"; "message": string; "data": TeacherConnection; "traceId": string };
/**
 * op095Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op095Response = { "code": "OK"; "message": string; "data": TeachingTaskList; "traceId": string };
/**
 * op096Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op096Response = { "code": "OK"; "message": string; "data": TeachingTask; "traceId": string };
/**
 * StudyMode：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 可选值：SCHOLAR、GENTLE、STRICT。
 */
export type StudyMode = "SCHOLAR" | "GENTLE" | "STRICT";
/**
 * StudyModeSetting：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：mode。
 * 必填：mode；其余字段按契约可选，具体可空性见类型。
 */
export type StudyModeSetting = { "mode": StudyMode };
/**
 * StudySupervisionTask：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、title、scheduledAt、started。
 * 必填：id、title、scheduledAt、started；其余字段按契约可选，具体可空性见类型。
 */
export type StudySupervisionTask = { "id": string; "title": string; "scheduledAt": (string) | (null); "started": boolean };
/**
 * StudyFocusTimer：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、title、focusStart、focusEnd。
 * 必填：id、title、focusStart、focusEnd；其余字段按契约可选，具体可空性见类型。
 */
export type StudyFocusTimer = { "id": string; "title": string; "focusStart": (string) | (null); "focusEnd": (string) | (null) };
/**
 * StudyReminderAction：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 可选值：START_RECOMMENDED、START_FIVE、START_TIMER。
 */
export type StudyReminderAction = "START_RECOMMENDED" | "START_FIVE" | "START_TIMER";
/**
 * StudyReminderCard：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：taskId、sourceTaskId、title、scheduledAt、scheduledLabel、round、action、text、priority、minutes。
 * 必填：taskId、sourceTaskId、title、scheduledAt、scheduledLabel、round、action、text、priority、minutes；其余字段按契约可选，具体可空性见类型。
 */
export type StudyReminderCard = { "taskId": string; "sourceTaskId": string; "title": string; "scheduledAt": string; "scheduledLabel": string; "round": number; "action": StudyReminderAction; "text": string; "priority": (number) | (null); "minutes": (number) | (null) };
/**
 * StudyCompletionFeedback：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、text。
 * 必填：id、text；其余字段按契约可选，具体可空性见类型。
 */
export type StudyCompletionFeedback = { "id": string; "text": string };
/**
 * StudySupervisionState：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：mode、date、tasks、reminders、timers、feedback。
 * 必填：mode、date、tasks、reminders、timers、feedback；其余字段按契约可选，具体可空性见类型。
 */
export type StudySupervisionState = { "mode": StudyMode; "date": string; "tasks": (StudySupervisionTask)[]; "reminders": (StudyReminderCard)[]; "timers": (StudyFocusTimer)[]; "feedback": (StudyCompletionFeedback) | (null) };
/**
 * StudySupervisionTaskAction：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 */
export type StudySupervisionTaskAction = ({ "action": "START" | "CONTINUE" | "STOP" | "COMPLETE" }) | ({ "action": "SCHEDULE"; "scheduledAt": string }) | ({ "action": "DISMISS"; "scheduledAt": string; "round": number });
/**
 * StudySupervisionTaskResult：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：ok。
 * 必填：ok；其余字段按契约可选，具体可空性见类型。
 */
export type StudySupervisionTaskResult = { "ok": true };
/**
 * Response97：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response97 = { "code": "OK"; "message": string; "data": StudyModeSetting; "traceId": string };
/**
 * Response98：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response98 = { "code": "OK"; "message": string; "data": StudyModeSetting; "traceId": string };
/**
 * Response99：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response99 = { "code": "OK"; "message": string; "data": StudySupervisionState; "traceId": string };
/**
 * Response100：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response100 = { "code": "OK"; "message": string; "data": StudySupervisionTaskResult; "traceId": string };
/**
 * TeachingSubmission：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：taskId、content、submittedAt、score、feedback、gradedAt、attachment。
 * 必填：taskId、content、submittedAt、score、feedback、gradedAt；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingSubmission = { "taskId": string; "content": string; "submittedAt": string; "score": number | null; "feedback": string | null; "gradedAt": string | null; "attachment"?: (TeachingAttachment) | (null) };
/**
 * TeachingClassTaskInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：title、description、deadline、requiresSubmission。
 * 必填：title、description、deadline；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingClassTaskInput = { "title": string; "description": string; "deadline": string; "requiresSubmission"?: boolean };
/**
 * TeachingClass：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、name、code、teacherName、memberCount。
 * 必填：id、name、code、teacherName、memberCount；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingClass = { "id": string; "name": string; "code": string; "teacherName": string; "memberCount": number };
/**
 * TeachingClassList：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items。
 * 必填：items；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingClassList = { "items": (TeachingClass)[] };
/**
 * TeachingClassInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：name、code。
 * 必填：name、code；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingClassInput = { "name": string; "code": string };
/**
 * TeachingClassJoinInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：code。
 * 必填：code；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingClassJoinInput = { "code": string };
/**
 * TeachingClassReference：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id。
 * 必填：id；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingClassReference = { "id": string };
/**
 * TeachingClassPublishResult：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：assignedCount。
 * 必填：assignedCount；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingClassPublishResult = { "assignedCount": number };
/**
 * TeachingSubmissionInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：version、content。
 * 必填：version、content；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingSubmissionInput = { "version": number; "content": string };
/**
 * TeachingGradeInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：version、score、feedback。
 * 必填：version、score、feedback；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingGradeInput = { "version": number; "score": number; "feedback": string };
/**
 * op101Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op101Response = { "code": "OK"; "message": string; "data": TeachingClassList; "traceId": string };
/**
 * op102Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op102Response = { "code": "OK"; "message": string; "data": TeachingClassReference; "traceId": string };
/**
 * op103Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op103Response = { "code": "OK"; "message": string; "data": TeachingClassList; "traceId": string };
/**
 * op104Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op104Response = { "code": "OK"; "message": string; "data": TeachingClassReference; "traceId": string };
/**
 * op105Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op105Response = { "code": "OK"; "message": string; "data": TeachingTask; "traceId": string };
/**
 * op106Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op106Response = { "code": "OK"; "message": string; "data": TeachingTask; "traceId": string };
/**
 * op107Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op107Response = { "code": "OK"; "message": string; "data": TeachingClassReference; "traceId": string };
/**
 * op108Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op108Response = { "code": "OK"; "message": string; "data": TeachingClassPublishResult; "traceId": string };
/**
 * EventTeachingTaskAssigned：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：eventId、type、resourceId、version、occurredAt、data。
 * 必填：eventId、type、resourceId、version、occurredAt、data；其余字段按契约可选，具体可空性见类型。
 */
export type EventTeachingTaskAssigned = { "eventId": string; "type": "teaching.task.assigned"; "resourceId": string; "version": number; "occurredAt": string; "data": { "taskId": string } };
/**
 * TeachingAttachment：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：fileName、sizeBytes。
 * 必填：fileName、sizeBytes；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingAttachment = { "fileName": string; "sizeBytes": number };
/**
 * TeachingPublishClassTarget：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：classId、studentIds。
 * 必填：classId；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingPublishClassTarget = { "classId": string; "studentIds"?: (string)[] };
/**
 * TeachingBatchInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：title、description、deadline、requiresSubmission、classes、studentIds。
 * 必填：title、description、deadline；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingBatchInput = { "title": string; "description": string; "deadline": string; "requiresSubmission"?: boolean; "classes"?: (TeachingPublishClassTarget)[]; "studentIds"?: (string)[] };
/**
 * TeachingAttachmentSubmissionInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：version、content、file。
 * 必填：version、file；其余字段按契约可选，具体可空性见类型。
 */
export type TeachingAttachmentSubmissionInput = { "version": number; "content"?: string; "file": string };
/**
 * op109Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op109Response = { "code": "OK"; "message": string; "data": TeacherStudentList; "traceId": string };
/**
 * op110Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op110Response = { "code": "OK"; "message": string; "data": TeachingClassPublishResult; "traceId": string };
/**
 * op111Response：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type op111Response = { "code": "OK"; "message": string; "data": TeachingTask; "traceId": string };
/**
 * Request114：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：workspace。
 * 必填：workspace；其余字段按契约可选，具体可空性见类型。
 */
export type Request114 = { "workspace": "STUDENT" | "TEACHER" | "ADMIN" };
/**
 * Response114：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response114 = { "code": "OK"; "message": string; "traceId": string; "data": AuthIdentity };
/**
 * Request115：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：email、purpose、token。
 * 必填：purpose；其余字段按契约可选，具体可空性见类型。
 */
export type Request115 = { "email"?: string; "purpose": "REGISTER" | "RESET" | "ACTIVATE"; "token"?: string };
/**
 * Response115：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response115 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Request116：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：email、code、password、confirmPassword。
 * 必填：email、code、password、confirmPassword；其余字段按契约可选，具体可空性见类型。
 */
export type Request116 = { "email": string; "code": string; "password": string; "confirmPassword": string };
/**
 * Request117：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：token。
 * 必填：token；其余字段按契约可选，具体可空性见类型。
 */
export type Request117 = { "token": string };
/**
 * Response117：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response117 = { "code": "OK"; "message": string; "traceId": string; "data": { "email": string; "legacy": boolean; "bootstrap": boolean } };
/**
 * Request118：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：token、code、password、confirmPassword、legacyPassword。
 * 必填：token、code、password、confirmPassword；其余字段按契约可选，具体可空性见类型。
 */
export type Request118 = { "token": string; "code": string; "password": string; "confirmPassword": string; "legacyPassword"?: string };
/**
 * Request119：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：email、currentPassword。
 * 必填：email、currentPassword；其余字段按契约可选，具体可空性见类型。
 */
export type Request119 = { "email": string; "currentPassword": string };
/**
 * Response119：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response119 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Request120：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：email、currentPassword、code。
 * 必填：email、currentPassword、code；其余字段按契约可选，具体可空性见类型。
 */
export type Request120 = { "email": string; "currentPassword": string; "code": string };
/**
 * Response121：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response121 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Response122：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response122 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Response123：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response123 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Request124：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：displayName、reason。
 * 必填：displayName、reason；其余字段按契约可选，具体可空性见类型。
 */
export type Request124 = { "displayName": string; "reason": string };
/**
 * Response124：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response124 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Request125：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：roles、reason。
 * 必填：roles、reason；其余字段按契约可选，具体可空性见类型。
 */
export type Request125 = { "roles": ("STUDENT" | "TEACHER" | "ADMIN")[]; "reason": string };
/**
 * Response125：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response125 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Request126：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：reason。
 * 必填：reason；其余字段按契约可选，具体可空性见类型。
 */
export type Request126 = { "reason": string };
/**
 * Response126：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response126 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Request127：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：reason。
 * 必填：reason；其余字段按契约可选，具体可空性见类型。
 */
export type Request127 = { "reason": string };
/**
 * Response127：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response127 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Request128：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：reason。
 * 必填：reason；其余字段按契约可选，具体可空性见类型。
 */
export type Request128 = { "reason": string };
/**
 * Response128：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response128 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Request129：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：reason。
 * 必填：reason；其余字段按契约可选，具体可空性见类型。
 */
export type Request129 = { "reason": string };
/**
 * Response129：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response129 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Request130：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：email、displayName、reason。
 * 必填：email、displayName、reason；其余字段按契约可选，具体可空性见类型。
 */
export type Request130 = { "email": string; "displayName": string; "reason": string };
/**
 * Response130：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response130 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Request131：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：email、reason。
 * 必填：email、reason；其余字段按契约可选，具体可空性见类型。
 */
export type Request131 = { "email": string; "reason": string };
/**
 * Response131：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response131 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Response132：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response132 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Response133：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response133 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Request134：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：name、reason。
 * 必填：name、reason；其余字段按契约可选，具体可空性见类型。
 */
export type Request134 = { "name": string; "reason": string };
/**
 * Response134：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response134 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Request135：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：permissions、reason。
 * 必填：permissions、reason；其余字段按契约可选，具体可空性见类型。
 */
export type Request135 = { "permissions": (string)[]; "reason": string };
/**
 * Response135：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response135 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Response136：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response136 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Response137：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response137 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * Request138：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：announcement、reason。
 * 必填：announcement、reason；其余字段按契约可选，具体可空性见类型。
 */
export type Request138 = { "announcement": string; "reason": string };
/**
 * Response138：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、traceId、data。
 * 必填：code、message、traceId、data；其余字段按契约可选，具体可空性见类型。
 */
export type Response138 = { "code": "OK"; "message": string; "traceId": string; "data": {  } };
/**
 * ExamScoreDimension：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：name、score、maxScore、feedback、questionId、questionVersionId、correct。
 * 必填：name、score、maxScore、feedback；其余字段按契约可选，具体可空性见类型。
 */
export type ExamScoreDimension = { "name": string; "score": number; "maxScore": number; "feedback": string; "questionId"?: (string) | (null); "questionVersionId"?: (string) | (null); "correct"?: (boolean) | (null) };
/**
 * MasteryEstimate：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：knowledgeId、sampleCount、mastery、confidence、stddev、weight、source、modelVersion。
 * 必填：knowledgeId、sampleCount、mastery、confidence、stddev、weight、source、modelVersion；其余字段按契约可选，具体可空性见类型。
 */
export type MasteryEstimate = { "knowledgeId": string; "sampleCount": number; "mastery": (number) | (null); "confidence": (number) | (null); "stddev": (number) | (null); "weight": (number) | (null); "source": "model" | "blend" | "bandit" | "greedy" | "rule"; "modelVersion": string };
/**
 * RecommendationReason：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：code、message、sampleCount、correctCount、prerequisiteId、mastery。
 * 必填：code、message；其余字段按契约可选，具体可空性见类型。
 */
export type RecommendationReason = { "code": string; "message": string; "sampleCount"?: number; "correctCount"?: number; "prerequisiteId"?: string; "mastery"?: (number) | (null) };
/**
 * KnowledgeRecommendation：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：questionVersionId、knowledgeId、confidence、stddev、weight、source、modelVersion、reason、questionId、rank、ucbScore。
 * 必填：questionVersionId、knowledgeId、confidence、stddev、weight、source、modelVersion、reason；其余字段按契约可选，具体可空性见类型。
 */
export type KnowledgeRecommendation = { "questionVersionId": string; "knowledgeId": string; "confidence": (number) | (null); "stddev": (number) | (null); "weight": (number) | (null); "source": "model" | "blend" | "bandit" | "greedy" | "rule"; "modelVersion": string; "reason": RecommendationReason; "questionId"?: string; "rank"?: number; "ucbScore"?: (number) | (null) };
/**
 * TrainingSequenceEvent：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：userId、eventId、source、sessionId、seq、questionVersionId、knowledgeId、subjectId、knowledgeVersion、difficultyGrade、status、correct、score、maxScore、scoreRatio、createdAt、scoredAt、durationMs、qualityFlags、attemptNo、changed。
 * 必填：userId、eventId、source、sessionId、seq、questionVersionId、knowledgeId、subjectId、knowledgeVersion、difficultyGrade、status、correct、score、maxScore、scoreRatio、createdAt、scoredAt、durationMs、qualityFlags；其余字段按契约可选，具体可空性见类型。
 */
export type TrainingSequenceEvent = { "userId": string; "eventId": string; "source": "practice" | "exam"; "sessionId": string; "seq": number; "questionVersionId": string; "knowledgeId": (string) | (null); "subjectId": (string) | (null); "knowledgeVersion": (number) | (null); "difficultyGrade": ("easy" | "medium" | "hard") | (null); "status": "answered" | "skipped" | "unanswered"; "correct": (boolean) | (null); "score": (number) | (null); "maxScore": (number) | (null); "scoreRatio": (number) | (null); "createdAt": string; "scoredAt": string; "durationMs": (number) | (null); "qualityFlags": (string)[]; "attemptNo"?: (number) | (null); "changed"?: (boolean) | (null) };
/**
 * MasteryEstimates：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：subjectId、asOf、items、algorithmVersion。
 * 必填：subjectId、asOf、items；其余字段按契约可选，具体可空性见类型。
 */
export type MasteryEstimates = { "subjectId": string; "asOf": string; "items": (KnowledgeMasteryDetail)[]; "algorithmVersion"?: string };
/**
 * Response139：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response139 = { "code": "OK"; "message": string; "data": MasteryEstimates; "traceId": string };
/**
 * KnowledgeRecommendations：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：subjectId、asOf、items、algorithmVersion。
 * 必填：subjectId、asOf、items；其余字段按契约可选，具体可空性见类型。
 */
export type KnowledgeRecommendations = { "subjectId": string; "asOf": string; "items": (KnowledgeRecommendation)[]; "algorithmVersion"?: string };
/**
 * Response140：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response140 = { "code": "OK"; "message": string; "data": KnowledgeRecommendations; "traceId": string };
/**
 * TrainingSequencePage：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items、page、pageSize、total、asOf、schemaVersion。
 * 必填：items、page、pageSize、total、asOf、schemaVersion；其余字段按契约可选，具体可空性见类型。
 */
export type TrainingSequencePage = { "items": (TrainingSequenceEvent)[]; "page": number; "pageSize": number; "total": number; "asOf": string; "schemaVersion": "training-sequence-v1" };
/**
 * Response141：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response141 = { "code": "OK"; "message": string; "data": TrainingSequencePage; "traceId": string };
/**
 * RecommendationScoreSample：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：year、scoreLine、sources。
 * 必填：year、scoreLine、sources；其余字段按契约可选，具体可空性见类型。
 */
export type RecommendationScoreSample = { "year": number; "scoreLine": number; "sources": (Source)[] };
/**
 * KnowledgeMasteryDetail：知识点掌握度扩展字段；兼容已发布的 MasteryEstimate。
 */
export type KnowledgeMasteryDetail = MasteryEstimate;
/**
 * MsgPerson：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、displayName。
 * 必填：id、displayName；其余字段按契约可选，具体可空性见类型。
 */
export type MsgPerson = { "id": string; "displayName": string };
/**
 * MsgSearchPerson：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、displayName、friend。
 * 必填：id、displayName、friend；其余字段按契约可选，具体可空性见类型。
 */
export type MsgSearchPerson = { "id": string; "displayName": string; "friend": boolean };
/**
 * MsgFriendRequest：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、senderId、recipientId、displayName、greeting、status、updatedAt。
 * 必填：id、senderId、recipientId、displayName、greeting、status、updatedAt；其余字段按契约可选，具体可空性见类型。
 */
export type MsgFriendRequest = { "id": string; "senderId": string; "recipientId": string; "displayName": string; "greeting": string; "status": "pending" | "accepted" | "rejected"; "updatedAt": string };
/**
 * MsgChat：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、senderId、recipientId、clientId、content、createdAt。
 * 必填：id、senderId、recipientId、clientId、content、createdAt；其余字段按契约可选，具体可空性见类型。
 */
export type MsgChat = { "id": number; "senderId": string; "recipientId": string; "clientId": string; "content": string; "createdAt": string };
/**
 * MsgConversation：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、displayName、content、createdAt、lastId、unread。
 * 必填：id、displayName、content、createdAt、lastId、unread；其余字段按契约可选，具体可空性见类型。
 */
export type MsgConversation = { "id": string; "displayName": string; "content": string; "createdAt": string; "lastId": number; "unread": number };
/**
 * MsgNotice：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：id、actorId、actorName、taskId、kind、title、content、createdAt、read。
 * 必填：id、actorId、actorName、taskId、kind、title、content、createdAt、read；其余字段按契约可选，具体可空性见类型。
 */
export type MsgNotice = { "id": number; "actorId": string; "actorName": string; "taskId": string; "kind": "task.assigned" | "task.submitted" | "task.graded" | "task.completed" | "task.cancelled"; "title": string; "content": string; "createdAt": string; "read": boolean };
/**
 * MsgOverview：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：unreadChats、unreadNotices、pendingRequests、revision。
 * 必填：unreadChats、unreadNotices、pendingRequests、revision；其余字段按契约可选，具体可空性见类型。
 */
export type MsgOverview = { "unreadChats": number; "unreadNotices": number; "pendingRequests": number; "revision": string };
/**
 * MsgHistory：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items、hasMore、friend、peerReadId。
 * 必填：items、hasMore、friend、peerReadId；其余字段按契约可选，具体可空性见类型。
 */
export type MsgHistory = { "items": (MsgChat)[]; "hasMore": boolean; "friend": boolean; "peerReadId": number };
/**
 * MsgNoticePage：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：items、hasMore。
 * 必填：items、hasMore；其余字段按契约可选，具体可空性见类型。
 */
export type MsgNoticePage = { "items": (MsgNotice)[]; "hasMore": boolean };
/**
 * MsgApplyInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：userId、greeting。
 * 必填：userId；其余字段按契约可选，具体可空性见类型。
 */
export type MsgApplyInput = { "userId": string; "greeting"?: string };
/**
 * MsgRespondInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：accept。
 * 必填：accept；其余字段按契约可选，具体可空性见类型。
 */
export type MsgRespondInput = { "accept": boolean };
/**
 * MsgSendInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：clientId、content。
 * 必填：clientId、content；其余字段按契约可选，具体可空性见类型。
 */
export type MsgSendInput = { "clientId": string; "content": string };
/**
 * MsgReadInput：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：lastReadId。
 * 必填：lastReadId；其余字段按契约可选，具体可空性见类型。
 */
export type MsgReadInput = { "lastReadId": number };
/**
 * Response_msg001：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response_msg001 = { "code": "OK"; "message": string; "data": MsgOverview; "traceId": string };
/**
 * Response_msg002：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response_msg002 = { "code": "OK"; "message": string; "data": { "items": (MsgSearchPerson)[] }; "traceId": string };
/**
 * Response_msg003：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response_msg003 = { "code": "OK"; "message": string; "data": { "items": (MsgPerson)[] }; "traceId": string };
/**
 * Response_msg004：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response_msg004 = { "code": "OK"; "message": string; "data": { "id": string }; "traceId": string };
/**
 * Response_msg005：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response_msg005 = { "code": "OK"; "message": string; "data": { "items": (MsgFriendRequest)[] }; "traceId": string };
/**
 * Response_msg006：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response_msg006 = { "code": "OK"; "message": string; "data": { "id": string }; "traceId": string };
/**
 * Response_msg007：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response_msg007 = { "code": "OK"; "message": string; "data": { "id": string }; "traceId": string };
/**
 * Response_msg008：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response_msg008 = { "code": "OK"; "message": string; "data": { "items": (MsgConversation)[] }; "traceId": string };
/**
 * Response_msg009：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response_msg009 = { "code": "OK"; "message": string; "data": MsgHistory; "traceId": string };
/**
 * Response_msg010：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response_msg010 = { "code": "OK"; "message": string; "data": MsgChat; "traceId": string };
/**
 * Response_msg011：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response_msg011 = { "code": "OK"; "message": string; "data": { "lastReadId": number }; "traceId": string };
/**
 * Response_msg012：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response_msg012 = { "code": "OK"; "message": string; "data": MsgNoticePage; "traceId": string };
/**
 * Response_msg013：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response_msg013 = { "code": "OK"; "message": string; "data": { "id": number }; "traceId": string };
/**
 * Response_msg014：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type Response_msg014 = { "code": "OK"; "message": string; "data": { "read": boolean }; "traceId": string };
/**
 * RecommendationFactor：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：name、score、weight。
 * 必填：name、score、weight；其余字段按契约可选，具体可空性见类型。
 */
export type RecommendationFactor = { "name": string; "score": (number) | (null); "weight": number };
/**
 * SchoolOptions：OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。
 * 字段：years、selectedYear、regions、majors、total。
 * 必填：years、selectedYear、regions、majors、total；其余字段按契约可选，具体可空性见类型。
 */
export type SchoolOptions = { "years": (number)[]; "selectedYear": (number) | (null); "regions": (string)[]; "majors": (string)[]; "total": number };
/**
 * ResponseSchoolOptions：接口统一响应封装，包含状态、提示、追踪标识和业务数据。
 * 字段：code、message、data、traceId。
 * 必填：code、message、data、traceId；其余字段按契约可选，具体可空性见类型。
 */
export type ResponseSchoolOptions = { "code": "OK"; "message": string; "data": SchoolOptions; "traceId": string };
/** 接口操作类型映射：以 operationId 索引请求 input 与响应 output，由统一执行器提供编译期约束。 */
export interface Operations {
  /** 获取 CSRF 令牌；GET /api/v1/session/csrf。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op001: { input: {  }; output: Csrf };
  /** 旧版 Session 登录（兼容）；POST /api/v1/session/login。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op002: { input: { body: LoginInput }; output: AuthIdentity };
  /** 旧版 Session 退出（兼容）；POST /api/v1/session/logout。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op003: { input: {  }; output: undefined };
  /** 获取本人备考档案；GET /api/v1/profile。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op004: { input: {  }; output: Profile };
  /** 替换本人备考档案；PUT /api/v1/profile。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op005: { input: { body: ProfileInput }; output: Profile };
  /** 上传私有图片或音频；POST /api/v1/files。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op006: { input: { body: FormData }; output: File };
  /** 下载本人私有附件；GET /api/v1/files/{id}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op007: { input: { path: { "id": string } }; output: Blob };
  /** 删除本人附件；DELETE /api/v1/files/{id}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op008: { input: { path: { "id": string } }; output: undefined };
  /** 查询本人异步任务及类型化结果；GET /api/v1/jobs/{id}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op009: { input: { path: { "id": string } }; output: Job };
  /** 订阅本人 SSE 事件；GET /api/v1/events。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op010: { input: {  }; output: EventPayload };
  /** 获取数字人形象与动作素材；GET /api/v1/avatar/assets。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op011: { input: { query?: { "shapeId"?: string } }; output: AvatarAssets };
  /** 获取数字人偏好；GET /api/v1/avatar/preferences。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op012: { input: {  }; output: AvatarPreferences };
  /** 更新形象模式声音与提醒时间；PUT /api/v1/avatar/preferences。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op013: { input: { body: AvatarPreferences }; output: AvatarPreferences };
  /** 文字或语音互动；POST /api/v1/avatar/interactions。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op014: { input: { body: AvatarInteractionInput }; output: Accepted };
  /** 每日打卡；POST /api/v1/avatar/checkins。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op015: { input: { body: CheckinInput }; output: Checkin };
  /** 获取督学状态与鼓励；GET /api/v1/avatar/supervision。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op016: { input: { query: { "date": string } }; output: Supervision };
  /** 获取督学提醒设置；GET /api/v1/avatar/reminders。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op017: { input: {  }; output: ReminderPreferences };
  /** 更新督学提醒设置；PUT /api/v1/avatar/reminders。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op018: { input: { body: ReminderPreferences }; output: ReminderPreferences };
  /** 分页查询院校专业；GET /api/v1/schools/programs。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op019: { input: { query: { "major"?: string; "region"?: string; "year": number; "score"?: number; "difficulty"?: "easy" | "medium" | "hard"; "page"?: number; "pageSize"?: number } }; output: ProgramPage };
  /** 推荐院校专业；POST /api/v1/schools/recommendations。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op020: { input: { body: RecommendationInput }; output: ProgramRecommendations };
  /** 查询院校历史指标；GET /api/v1/schools/programs/{id}/facts。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op021: { input: { path: { "id": string }; query: { "year": number; "metricTypes"?: ("scoreLine" | "enrollment" | "admissionRatio")[] } }; output: ProgramFacts };
  /** 对比二至四个院校专业；POST /api/v1/schools/comparisons。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op022: { input: { body: ComparisonInput }; output: ProgramComparison };
  /** 评估录取概率与风险；POST /api/v1/schools/evaluations。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op023: { input: { body: EvaluationInput }; output: Accepted };
  /** 获取本人择校评估；GET /api/v1/schools/evaluations/{id}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op024: { input: { path: { "id": string } }; output: SchoolEvaluation };
  /** 公共课知识体系；GET /api/v1/public-courses/knowledge。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op025: { input: { query: { "subject": "politics" | "english" | "math"; "examType": string; "year": number } }; output: KnowledgeTree };
  /** 分层讲解知识点；POST /api/v1/public-courses/explanations。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op026: { input: { body: PublicExplanationInput }; output: Accepted };
  /** 高频易错及背诵考点；GET /api/v1/public-courses/exam-points。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op027: { input: { query: { "subject": "politics" | "english" | "math"; "type": "highFrequency" | "errorProne" | "memorize" } }; output: ExamPoints };
  /** 英语词汇长难句作文辅导；POST /api/v1/public-courses/english/tasks。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op028: { input: { body: EnglishTaskInput }; output: Accepted };
  /** 政治大纲预测背诵时政辅导；POST /api/v1/public-courses/politics/tasks。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op029: { input: { body: PoliticsTaskInput }; output: Accepted };
  /** 数学推导题型与解题指导；POST /api/v1/public-courses/math/tasks。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op030: { input: { body: MathTaskInput }; output: Accepted };
  /** 获取专业课学科配置；GET /api/v1/professional-courses/subjects。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op031: { input: { query: { "discipline": "computer" | "education" | "economicsManagement" | "medicine"; "programId": string; "year": number } }; output: Subjects };
  /** 专业课知识体系；GET /api/v1/professional-courses/knowledge。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op032: { input: { query: { "subjectId": string; "bookEdition": string } }; output: KnowledgeTree };
  /** 参考书章节讲解；POST /api/v1/professional-courses/book-explanations。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op033: { input: { body: BookExplanationInput }; output: Accepted };
  /** 专业课历年真题；GET /api/v1/professional-courses/past-questions。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op034: { input: { query: { "subjectId": string; "year"?: number; "knowledgeId"?: string; "page"?: number; "pageSize"?: number } }; output: PastQuestionPage };
  /** 专业课真题分层讲解；POST /api/v1/professional-courses/explanations。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op035: { input: { body: ProfessionalExplanationInput }; output: Accepted };
  /** 专业课考点预测；POST /api/v1/professional-courses/predictions。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op036: { input: { body: PredictionInput }; output: Accepted };
  /** 创建多轮答疑会话；POST /api/v1/qa/conversations。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op037: { input: { body: ConversationInput }; output: Conversation };
  /** 识别题目图片；POST /api/v1/qa/image-recognitions。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op038: { input: { body: RecognitionInput }; output: Accepted };
  /** 发送文字题或已确认图片题；POST /api/v1/qa/conversations/{id}/messages。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op039: { input: { path: { "id": string }; body: QaMessageInput }; output: MessageAccepted };
  /** 分页获取会话消息；GET /api/v1/qa/conversations/{id}/messages。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op040: { input: { path: { "id": string }; query?: { "page"?: number; "pageSize"?: number } }; output: MessagePage };
  /** 获取最终答疑消息；GET /api/v1/qa/messages/{id}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op041: { input: { path: { "id": string } }; output: QaMessage };
  /** 取消生成；POST /api/v1/qa/messages/{id}/cancel。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op042: { input: { path: { "id": string }; body: CancelMessageInput }; output: QaMessage };
  /** 创建日练周测专项训练；POST /api/v1/practice/sessions。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op043: { input: { body: PracticeSessionInput }; output: PracticeSession };
  /** 获取本人练习试题；GET /api/v1/practice/sessions/{id}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op044: { input: { path: { "id": string } }; output: PracticeSession };
  /** 提交单题作答与批改；POST /api/v1/practice/sessions/{id}/attempts。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op045: { input: { path: { "id": string }; body: PracticeAttemptInput }; output: PracticeAttempt };
  /** 分页查询本人错题；GET /api/v1/practice/wrong-items。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op046: { input: { query?: { "subjectId"?: string; "knowledgeId"?: string; "page"?: number; "pageSize"?: number } }; output: WrongItemPage };
  /** 分页查询错题作答历史；GET /api/v1/practice/wrong-items/{id}/history。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op047: { input: { path: { "id": string }; query?: { "page"?: number; "pageSize"?: number } }; output: AttemptPage };
  /** 获取同类专项试题；GET /api/v1/practice/similar-questions。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op048: { input: { query: { "questionId": string; "knowledgeId": string; "difficulty": "easy" | "medium" | "hard" } }; output: SimilarQuestions };
  /** 知识点掌握进度；GET /api/v1/practice/knowledge-progress。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op049: { input: { query: { "subjectId": string; "timeRange": "week" | "month" | "all" } }; output: KnowledgeProgress };
  /** 生成候选学习计划；POST /api/v1/plans。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op050: { input: { body: PlanInput }; output: Accepted };
  /** 查询日周月学习计划；GET /api/v1/plans/{id}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op051: { input: { path: { "id": string }; query: { "view": "day" | "week" | "month"; "date": string } }; output: Plan };
  /** 调整候选计划任务；PATCH /api/v1/plans/{id}/tasks/{taskId}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op052: { input: { path: { "id": string; "taskId": string }; body: PlanTaskPatch }; output: PlanTask };
  /** 确认候选计划；POST /api/v1/plans/{id}/confirm。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op053: { input: { path: { "id": string }; body: PlanConfirmInput }; output: Plan };
  /** 根据进度调整计划；POST /api/v1/plans/{id}/adjustments。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op054: { input: { path: { "id": string }; body: PlanAdjustmentInput }; output: Accepted };
  /** 标记计划任务完成；POST /api/v1/plans/{id}/tasks/{taskId}/complete。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op055: { input: { path: { "id": string; "taskId": string }; body: CompleteTaskInput }; output: PlanTask };
  /** 查询计划完成进度；GET /api/v1/plans/{id}/progress。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op056: { input: { path: { "id": string }; query: { "timeRange": "week" | "month" | "all" } }; output: PlanProgress };
  /** 分页查询模考试卷；GET /api/v1/mock-exams/papers。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op057: { input: { query: { "subject": "politics" | "english" | "math"; "examType": string; "year"?: number; "page"?: number; "pageSize"?: number } }; output: PaperPage };
  /** 开始模考；POST /api/v1/mock-exams/sessions。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op058: { input: { body: ExamStartInput }; output: ExamSession };
  /** 恢复本人模考会话与已存答案；GET /api/v1/mock-exams/sessions/{id}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op059: { input: { path: { "id": string } }; output: ExamSession };
  /** 自动保存单题答案；PUT /api/v1/mock-exams/sessions/{id}/answers/{qid}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op060: { input: { path: { "id": string; "qid": string }; body: ExamAnswerInput }; output: SavedAnswer };
  /** 交卷并异步评分；POST /api/v1/mock-exams/sessions/{id}/submit。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op061: { input: { path: { "id": string }; body: ExamSubmitInput }; output: Submission };
  /** 查询模考成绩与评分状态；GET /api/v1/mock-exams/sessions/{id}/result。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op062: { input: { path: { "id": string } }; output: ExamResult };
  /** 查询同试卷版本匿名排名；GET /api/v1/mock-exams/papers/{id}/ranking。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op063: { input: { path: { "id": string }; query: { "paperVersionId": string; "page"?: number; "pageSize"?: number } }; output: Ranking };
  /** 考前估分与冲刺策略；POST /api/v1/mock-exams/estimates。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op064: { input: { body: ScoreEstimateInput }; output: Accepted };
  /** 创建专业英语压力复试；POST /api/v1/interviews。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op065: { input: { body: InterviewInput }; output: Interview };
  /** 提交复试回答并生成追问；POST /api/v1/interviews/{id}/turns。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op066: { input: { path: { "id": string }; body: InterviewTurnInput }; output: Accepted };
  /** 结束复试并生成总结；POST /api/v1/interviews/{id}/finish。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op067: { input: { path: { "id": string }; body: InterviewFinishInput }; output: Accepted };
  /** 查询复试总结；GET /api/v1/interviews/{id}/result。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op068: { input: { path: { "id": string } }; output: InterviewReport };
  /** 自我介绍批改；POST /api/v1/interviews/self-introduction-reviews。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op069: { input: { body: IntroductionReviewInput }; output: Accepted };
  /** 查询复试礼仪与流程；GET /api/v1/interviews/guidance。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op070: { input: { query: { "type": "etiquette" | "process"; "programId": string } }; output: InterviewGuidance };
  /** 记录学习事实；POST /api/v1/analytics/study-events。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op071: { input: { body: StudyEvent }; output: StudyEventSaved };
  /** 学习数据总览与曲线；GET /api/v1/analytics/dashboard。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op072: { input: { query: { "from": string; "to": string; "subjectId"?: string; "timezone": "Asia/Shanghai" } }; output: Dashboard };
  /** 薄弱知识点雷达；GET /api/v1/analytics/weakness-radar。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op073: { input: { query: { "subjectId": string; "from": string; "to": string } }; output: WeaknessRadar };
  /** 本人学习周报；GET /api/v1/analytics/weekly-reports。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op074: { input: { query: { "weekStart": string; "timezone": "Asia/Shanghai" } }; output: WeeklyReport };
  /** 分页查询政策和院校通知；GET /api/v1/news/notices。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op075: { input: { query: { "programId"?: string; "region"?: string; "year": number; "page"?: number; "pageSize"?: number } }; output: NoticePage };
  /** 查看政策版本差异；GET /api/v1/news/notices/{id}/changes。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op076: { input: { path: { "id": string }; query: { "fromVersion": number; "toVersion": number } }; output: NoticeChanges };
  /** 获取本人关注范围；GET /api/v1/news/follows。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op077: { input: {  }; output: NewsFollows };
  /** 更新院校政策关注范围；PUT /api/v1/news/follows。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op078: { input: { body: NewsFollows }; output: NewsFollows };
  /** 获取报名确认准考证初试日期；GET /api/v1/news/milestones。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op079: { input: { query: { "year": number; "region"?: string; "programId"?: string } }; output: Milestones };
  /** 分页获取本人通知与补取游标；GET /api/v1/news/notifications。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op080: { input: { query?: { "afterEventId"?: string; "unreadOnly"?: boolean; "page"?: number; "pageSize"?: number } }; output: NotificationPage };
  /** 标记通知已读；POST /api/v1/news/notifications/{id}/read。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op081: { input: { path: { "id": string }; body: NotificationReadInput }; output: Notification };
  /** 注册并登录（JWT）；POST /api/v1/auth/register。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op082: { input: { body: AuthRegisterInput }; output: AuthIdentity };
  /** 登录（JWT）；POST /api/v1/auth/login。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op083: { input: { body: AuthLoginInput }; output: AuthIdentity };
  /** 获取当前登录用户；GET /api/v1/auth/me。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op084: { input: {  }; output: AuthIdentity };
  /** 退出登录并撤销 JWT；POST /api/v1/auth/logout。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op085: { input: {  }; output: undefined };
  /** 上传数字人聊天附件；POST /api/v1/avatar/attachments。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op086: { input: { body: FormData }; output: ChatAttachmentCreated };
  /** 查询指导学生；GET /api/v1/teacher/students。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op087: { input: {  }; output: TeacherStudentList };
  /** 读取授权学习概况；GET /api/v1/teacher/students/{id}/summary。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op088: { input: { path: { "id": string } }; output: TeacherStudentSummary };
  /** 老师查询教学任务；GET /api/v1/teacher/tasks。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op089: { input: {  }; output: TeachingTaskList };
  /** 老师布置教学任务；POST /api/v1/teacher/tasks。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op090: { input: { body: TeachingTaskInput }; output: TeachingTask };
  /** 老师取消自己的任务；PATCH /api/v1/teacher/tasks/{id}/cancel。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op091: { input: { path: { "id": string }; body: TeachingVersionInput }; output: TeachingTask };
  /** 学生查询指导老师；GET /api/v1/teaching/teachers。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op092: { input: {  }; output: TeachingTeacherList };
  /** 学生授权指导关系；POST /api/v1/teaching/teachers/{id}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op093: { input: { path: { "id": string } }; output: TeacherConnection };
  /** 学生撤销指导关系；DELETE /api/v1/teaching/teachers/{id}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op094: { input: { path: { "id": string } }; output: TeacherConnection };
  /** 学生查询自己的任务；GET /api/v1/teaching/tasks。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op095: { input: {  }; output: TeachingTaskList };
  /** 学生完成自己的任务；PATCH /api/v1/teaching/tasks/{id}/complete。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op096: { input: { path: { "id": string }; body: TeachingVersionInput }; output: TeachingTask };
  /** 读取督学模式；GET /api/v1/study-mode。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op097: { input: {  }; output: StudyModeSetting };
  /** 保存督学模式；PUT /api/v1/study-mode。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op098: { input: { body: StudyModeSetting }; output: StudyModeSetting };
  /** 读取数字人督学状态；GET /api/v1/study-supervision。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op099: { input: { query?: { "date"?: string } }; output: StudySupervisionState };
  /** 执行数字人督学操作；PUT /api/v1/study-supervision/tasks/{taskId}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op100: { input: { path: { "taskId": string }; body: StudySupervisionTaskAction }; output: StudySupervisionTaskResult };
  /** 查询自己的班级；GET /api/v1/teacher/classes。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op101: { input: {  }; output: TeachingClassList };
  /** 创建班级；POST /api/v1/teacher/classes。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op102: { input: { body: TeachingClassInput }; output: TeachingClassReference };
  /** 查询已加入班级；GET /api/v1/teaching/classes。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op103: { input: {  }; output: TeachingClassList };
  /** 按班级编号加入；POST /api/v1/teaching/classes/join。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op104: { input: { body: TeachingClassJoinInput }; output: TeachingClassReference };
  /** 提交文本作业；POST /api/v1/teaching/tasks/{id}/submission。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op105: { input: { path: { "id": string }; body: TeachingSubmissionInput }; output: TeachingTask };
  /** 批改作业并给分；PATCH /api/v1/teacher/tasks/{id}/grade。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op106: { input: { path: { "id": string }; body: TeachingGradeInput }; output: TeachingTask };
  /** 退出班级；DELETE /api/v1/teaching/classes/{id}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op107: { input: { path: { "id": string } }; output: TeachingClassReference };
  /** 向班级成员布置任务；POST /api/v1/teacher/classes/{id}/tasks。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op108: { input: { path: { "id": string }; body: TeachingClassTaskInput }; output: TeachingClassPublishResult };
  /** 查看本人班级成员；GET /api/v1/teacher/classes/{id}/students。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op109: { input: { path: { "id": string } }; output: TeacherStudentList };
  /** 向多个班级及选定学生发布同一教学任务；POST /api/v1/teacher/tasks/publish。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op110: { input: { body: TeachingBatchInput }; output: TeachingClassPublishResult };
  /** 提交带附件的作业；POST /api/v1/teaching/tasks/{id}/submission/attachment。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op111: { input: { path: { "id": string }; body: FormData }; output: TeachingTask };
  /** 下载自己的作业附件；GET /api/v1/teaching/tasks/{id}/submission/attachment。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op112: { input: { path: { "id": string } }; output: Blob };
  /** 下载所布置任务的作业附件；GET /api/v1/teacher/tasks/{id}/submission/attachment。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op113: { input: { path: { "id": string } }; output: Blob };
  /** 切换已获授工作空间；POST /api/v1/auth/workspace。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op114: { input: { body: Request114 }; output: AuthIdentity };
  /** 请求邮箱验证码；POST /api/v1/auth/email/code。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op115: { input: { body: Request115 }; output: {  } };
  /** 重置密码；POST /api/v1/auth/password/reset。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op116: { input: { body: Request116 }; output: undefined };
  /** 验证邀请；POST /api/v1/auth/invitation/check。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op117: { input: { body: Request117 }; output: { "email": string; "legacy": boolean; "bootstrap": boolean } };
  /** 激活或认领账号；POST /api/v1/auth/invitation/activate。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op118: { input: { body: Request118 }; output: undefined };
  /** 向新邮箱发送验证码；POST /api/v1/auth/email/change-code。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op119: { input: { body: Request119 }; output: {  } };
  /** 确认更换邮箱；POST /api/v1/auth/email/change。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op120: { input: { body: Request120 }; output: undefined };
  /** 查看账号列表；GET /api/v1/admin/users。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op121: { input: { query?: { "page"?: number; "email"?: string; "role"?: "STUDENT" | "TEACHER" | "ADMIN" } }; output: {  } };
  /** 查看待认领历史账号；GET /api/v1/admin/users/legacy。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op122: { input: {  }; output: {  } };
  /** 查看用户详情；GET /api/v1/admin/users/{id}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op123: { input: { path: { "id": string } }; output: {  } };
  /** 编辑用户姓名；PATCH /api/v1/admin/users/{id}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op124: { input: { path: { "id": string }; body: Request124 }; output: {  } };
  /** 变更用户角色；PUT /api/v1/admin/users/{id}/roles。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op125: { input: { path: { "id": string }; body: Request125 }; output: {  } };
  /** 停用账号；POST /api/v1/admin/users/{id}/disable。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op126: { input: { path: { "id": string }; body: Request126 }; output: {  } };
  /** 启用账号；POST /api/v1/admin/users/{id}/enable。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op127: { input: { path: { "id": string }; body: Request127 }; output: {  } };
  /** 重发邀请；POST /api/v1/admin/users/{id}/invitation/resend。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op128: { input: { path: { "id": string }; body: Request128 }; output: {  } };
  /** 取消邀请；POST /api/v1/admin/users/{id}/invitation/cancel。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op129: { input: { path: { "id": string }; body: Request129 }; output: {  } };
  /** 发放老师账号；POST /api/v1/admin/teachers。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op130: { input: { body: Request130 }; output: {  } };
  /** 发起历史账号邮箱认领；POST /api/v1/admin/users/{id}/legacy-binding。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op131: { input: { path: { "id": string }; body: Request131 }; output: {  } };
  /** 查看角色和权限；GET /api/v1/admin/roles。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op132: { input: {  }; output: {  } };
  /** 查看权限目录；GET /api/v1/admin/permissions。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op133: { input: {  }; output: {  } };
  /** 编辑角色名称；PATCH /api/v1/admin/roles/{role}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op134: { input: { path: { "role": string }; body: Request134 }; output: {  } };
  /** 更新角色权限；PUT /api/v1/admin/roles/{role}/permissions。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op135: { input: { path: { "role": string }; body: Request135 }; output: {  } };
  /** 查看管理审计记录；GET /api/v1/admin/audit。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op136: { input: { query?: { "page"?: number } }; output: {  } };
  /** 查看平台配置；GET /api/v1/admin/settings。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op137: { input: {  }; output: {  } };
  /** 更新平台配置；PUT /api/v1/admin/settings。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op138: { input: { body: Request138 }; output: {  } };
  /** 知识点掌握度估计；GET /api/v1/analytics/mastery-estimates。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op139: { input: { query: { "subjectId": string } }; output: MasteryEstimates };
  /** 推荐练习与依据；GET /api/v1/analytics/recommendations。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op140: { input: { query: { "subjectId": string } }; output: KnowledgeRecommendations };
  /** 导出本人训练序列；GET /api/v1/analytics/training-sequence。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  op141: { input: { query?: { "subjectId"?: string; "page"?: number; "pageSize"?: number; "asOf"?: string } }; output: TrainingSequencePage };
  /** 未读数与消息状态摘要；GET /api/v1/messages/overview。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  msg001: { input: {  }; output: MsgOverview };
  /** 按完整邮箱或用户 ID 查找好友；GET /api/v1/messages/users。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  msg002: { input: { query: { "q": string } }; output: { "items": (MsgSearchPerson)[] } };
  /** 查看通讯录；GET /api/v1/messages/friends。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  msg003: { input: {  }; output: { "items": (MsgPerson)[] } };
  /** 删除好友并保留历史；DELETE /api/v1/messages/friends/{id}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  msg004: { input: { path: { "id": string } }; output: { "id": string } };
  /** 查看收发好友申请；GET /api/v1/messages/requests。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  msg005: { input: {  }; output: { "items": (MsgFriendRequest)[] } };
  /** 发送好友验证申请；POST /api/v1/messages/requests。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  msg006: { input: { body: MsgApplyInput }; output: { "id": string } };
  /** 接受或拒绝好友申请；POST /api/v1/messages/requests/{id}/respond。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  msg007: { input: { path: { "id": string }; body: MsgRespondInput }; output: { "id": string } };
  /** 查看最近会话及未读数；GET /api/v1/messages/conversations。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  msg008: { input: {  }; output: { "items": (MsgConversation)[] } };
  /** 分页读取私聊历史；GET /api/v1/messages/chats/{id}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  msg009: { input: { path: { "id": string }; query?: { "before"?: number; "limit"?: number } }; output: MsgHistory };
  /** 向好友发送文字消息；POST /api/v1/messages/chats/{id}。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  msg010: { input: { path: { "id": string }; body: MsgSendInput }; output: MsgChat };
  /** 更新会话阅读位置；POST /api/v1/messages/chats/{id}/read。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  msg011: { input: { path: { "id": string }; body: MsgReadInput }; output: { "lastReadId": number } };
  /** 分页查看教学通知；GET /api/v1/messages/notices。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  msg012: { input: { query?: { "before"?: number; "limit"?: number } }; output: MsgNoticePage };
  /** 阅读本人的教学通知；POST /api/v1/messages/notices/{id}/read。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  msg013: { input: { path: { "id": string } }; output: { "id": number } };
  /** 标记本人教学通知全部已读；POST /api/v1/messages/notices/read-all。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  msg014: { input: {  }; output: { "read": boolean } };
  /** 订阅消息状态变更 SSE；GET /api/v1/messages/events。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  msg015: { input: {  }; output: EventPayload };
  /** 轮换刷新令牌并续期访问令牌；POST /api/v1/auth/refresh。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  authRefresh: { input: {  }; output: undefined };
  /** 获取可用择校年份和筛选项；GET /api/v1/schools/options。input 为路径、查询及正文参数，output 为解包后的业务数据。 */
  schoolOptions: { input: { query?: { "year"?: number } }; output: SchoolOptions };
}

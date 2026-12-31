# Tesltec — خط مبنا و ممیزی وابستگی‌ها
**تاریخ ثبت:** 2026-12-31  
**مخزن:** \`emanshahbaz405-gif/Tesltec\`  
**شاخه:** \`main\`  
**Commit خط مبنا:** \`9e1ceb6fb6a66224c6022df7f1130a6a13406ec4\`  
**Tree:** \`344b0cdf64d0d1972b1cdd1636d6bac2c549c10f\`  
**وضعیت امضای commit:** unsigned  
**تعداد فایل‌های ثبت‌شده در tree:** 148

این سند خط مبنای مرحله صفر است. در این مرحله کد اجرایی یا schema پایگاه داده بازنویسی نشده است. هدف، ثبت وضعیت واقعی، مسیرهای وابستگی، آزمون‌ها و ریسک‌های مهاجرت است.

## 1. وضعیت مخزن و CI در لحظهٔ خط مبنا

آخرین commit روی main در زمان ممیزی همان \`9e1ceb6fb6a66224c6022df7f1130a6a13406ec4\` با پیام \`Correct escaped prompt contract test literals\` و زمان ثبت \`2026-12-31T13:03:47Z\` بود.

| Workflow | Run | نتیجه | تفسیر |
|---|---:|---|---|
| Qwen English-Persian and evidence acceptance | [52969607334](https://github.com/emanshahbaz405-gif/Tesltec/actions/runs/52969607334) | Failure | چهار سناریوی معنایی تعارض/تجمیع تاریخ شکست خوردند؛ آزمون قرارداد JSON به‌تنهایی کافی نیست. |
| Android validation | [52969607289](https://github.com/emanshahbaz405-gif/Tesltec/actions/runs/52969607289) | Failure | شکست‌های Qwen در گیت Android نیز مانع پذیرش شدند؛ آزمون‌های حافظه و بخش‌های اصلی ذخیره‌سازی موفق بودند. |
| Android private-storage smoke | [52969607245](https://github.com/emanshahbaz405-gif/Tesltec/actions/runs/52969607245) | Success | آزمون مستقل فضای خصوصی موفق بود. |

در این خط مبنا هیچ APK انتشار یا APK قابل نصب برای کاربر ساخته/منتشر نشده است. اجرای CI روی Emulator x86_64، پذیرش Runtime روی POCO M4 Pro/ARM64 را اثبات نمی‌کند.

## 2. نقشهٔ ماژول‌ها و وابستگی

\`\`\`text
app (Android / Jetpack Compose)
 ├─ MainActivity
 │   ├─ ModelProvider (LocalModelProvider | HttpModelProvider)
 │   ├─ AssistantCoordinator + StructuredPlanParser
 │   ├─ ToolRegistry + ToolApprovalGate + ToolAuditStore
 │   ├─ ProjectKnowledgeContextBuilder
 │   │   ├─ EncryptedProjectMemoryStore
 │   │   ├─ ProjectDocumentStore
 │   │   └─ HybridKnowledgeRanker / E5
 │   ├─ ConversationStore / AssistantRunStore
 │   └─ ProviderConnectionManager / MCP manager
 ├─ documents: TXT/Markdown, PDF/OCR, DOCX, XLSX
 ├─ memory: encrypted project memory + proposals
 └─ runtime: Qwen / llama.cpp JNI, E5, Alpine/PRoot
       │
       ▼
core (provider-neutral contracts and deterministic logic)
 ├─ ModelProvider / HttpModelProvider
 ├─ AssistantCoordinator / StructuredPlanParser
 ├─ DocumentChunker / HybridKnowledgeRanker
 ├─ SourceDateComparison / UntrustedEvidenceEnvelope
 ├─ MCP HTTP client / GitHub connector
 └─ task, memory, approval and Pi protocol contracts
       ▲
       │
tools
 ├─ ToolContract / ToolRegistry
 └─ GitHub read-only + project memory tools
\`\`\`

این نقشه نشان می‌دهد UI هنوز composition root و محل بخشی از orchestration است؛ هسته‌های موجود جدا هستند، اما همهٔ مسیرها هنوز از یک workflow service مستقل عبور نمی‌کنند.

## 3. مصرف‌کنندگان واقعی قراردادهای کلیدی

### ModelProvider
- تعریف: \`core/src/main/java/ai/tesltec/core/model/ModelProvider.kt\`
- آداپتورهای HTTP: \`core/src/main/java/ai/tesltec/core/model/HttpModelProvider.kt\`
- آداپتور محلی: \`app/src/main/java/ai/tesltec/app/runtime/LocalModelProvider.kt\`
- مصرف مستقیم محصول: \`app/src/main/java/ai/tesltec/app/MainActivity.kt\`؛ مکالمه، برنامه‌ریزی ساختاریافته، دستیارهای تخصصی و جمع‌بندی.
- مصرف مستقل فعلی: \`core/.../knowledge/SourceDateComparison.kt\`؛ استخراج یک‌منبعی تاریخ.
- آزمون‌ها: قرارداد/استریم/اعتبارسنجی HTTP، تست LocalModelProvider، آزمون inference و آزمون‌های Qwen.

قرارداد فعلی \`complete(List<ModelMessage>): ModelMessage\` و \`stream(...)\` متن‌محور است؛ tool call هنوز به‌صورت پیام نوع‌دار عمومی در قرارداد ModelProvider تعریف نشده است.

### AssistantCoordinator
- تعریف: \`core/src/main/java/ai/tesltec/core/agents/AssistantCoordinator.kt\`
- مصرف‌کنندهٔ اجرایی: \`app/src/main/java/ai/tesltec/app/MainActivity.kt\`
- آزمون: \`core/src/test/java/ai/tesltec/core/agents/AssistantCoordinatorTest.kt\`
- نقش واقعی: ساخت plan داخلی، ساخت context handoff، ثبت خروجی و محاسبه progress. خودش مدل را فراخوانی یا ابزار اجرا نمی‌کند؛ MainActivity provider و اجرای مراحل را مدیریت می‌کند.

### ToolRegistry
- تعریف و سیاست اجرا: \`tools/src/main/java/ai/tesltec/tools/ToolContract.kt\`
- composition root و ثبت ابزارها: \`app/src/main/java/ai/tesltec/app/MainActivity.kt\`
- اتصال MCP و ثبت/جایگزینی ابزارهای کشف‌شده: \`app/src/main/java/ai/tesltec/app/connectors/McpServerManager.kt\`
- ابزارهای فعلی: GitHub خواندنی و حافظهٔ پروژه؛ ذخیره حافظه با تأیید.
- آزمون‌ها: \`tools/src/test/.../ToolRegistryTest.kt\` و \`app/src/androidTest/.../ToolAuditStoreInstrumentedTest.kt\`.

## 4. پایگاه داده و مهاجرت SQLite

در tree فعلی هیچ فایل مهاجرت \`.sql\` وجود ندارد. ذخیره‌سازی‌ها با \`SQLiteOpenHelper\` و DDL در کد Kotlin ساخته می‌شوند؛ معماری مستند قدیمی که Room را پیش‌فرض معرفی می‌کند، با پیاده‌سازی فعلی هم‌خوان نیست.

| پایگاه داده | نسخه | وضعیت onUpgrade |
|---|---:|---|
| \`tesltec_conversations.db\` | 1 | ارتقا عمداً خطا می‌دهد؛ migration موجود نیست. |
| \`tesltec_documents.db\` | 1 | ارتقا عمداً خطا می‌دهد؛ migration موجود نیست. |
| \`tesltec_memory.db\` | 4 | مهاجرت صریح 1→2 (priority/updated_at/expires_at و index)، 2→3 (index)، 3→4 (assistant_id و رمزنگاری مجدد با AAD جدید). |
| \`tesltec_assistant_runs.db\` | 1 | ارتقا عمداً خطا می‌دهد؛ migration موجود نیست. |
| \`tesltec_tasks.db\` | 1 | ارتقا عمداً خطا می‌دهد؛ migration موجود نیست. |
| \`tesltec_tool_audit.db\` | 2 | مهاجرت 1→2 برای جدول \`tool_request_claims\`. |
| \`tesltec_assistants.db\` | 1 | ارتقا عمداً خطا می‌دهد؛ migration موجود نیست. |

**تصمیم مرحله صفر:** هیچ schema جدیدی اضافه نشود؛ در مرحلهٔ اول نیز به پایگاه‌های داده دست زده نمی‌شود. هر توسعهٔ بعدی که به schema نیاز دارد باید migration صریح، تراکنشی و دارای آزمون ارتقای نسخهٔ واقعی داشته باشد. به‌خصوص داده‌های رمز‌شده نباید با تغییر AAD یا کلید بدون migration و آزمون حفظ شوند.

## 5. موجودی آزمون‌ها

در tree مبنا 38 فایل آزمون وجود داشت:

| مجموعه | تعداد فایل |
|---|---:|
| Core unit tests | 12 |
| Tools unit tests | 1 |
| App unit tests | 7 |
| Android instrumentation tests | 18 |
| **جمع** | **38** |

### پوشش‌های موجود
- Core: قراردادهای HTTP model، streaming، validation، ModelCatalog، coordinator و parser برنامه، MCP HTTP، chunking، hybrid ranker، evidence envelope و SourceDateComparison.
- Tools: چرخهٔ اجرای read-only و write با تأیید و audit.
- App unit: provider connection، قالب سند، memory proposal، LocalModelProvider، مدل repository، prompt builder و Pi runtime policy.
- Instrumentation: تاریخچهٔ اجرا، PDF/OCR، DOCX، XLSX، ذخیره سند، project knowledge، حافظهٔ رمز‌شده، runtime host، embedding، evidence evaluator، Qwen و tool audit.

### شکاف‌های آزمون در خط مبنا
1. آزمون مستقل و جامع برای تشخیص نوع تاریخ (نصب در برابر چاپ/بازبینی/بازرسی/ساخت/تحویل) وجود نداشت.
2. تبدیل و اعتبارسنجی تاریخ شمسی به میلادی در مسیر SourceDateComparison پوشش نداشت.
3. آزمون برابری یک تاریخ شمسی و معادل میلادی وجود نداشت.
4. آزمون صریح برای تاریخ نامعتبر، تاریخ مبهم، چند تاریخ نصب در یک سند و قالب‌های پشتیبانی‌نشده ناقص بود.
5. آزمون مقاوم در برابر prompt injection در خود مسیر مقایسهٔ تاریخ محدود بود.
6. SourceDateComparison فقط در تست‌های Core و Instrumentation به کار می‌رفت و به مسیر پرسش کاربر از اسناد پروژه وصل نبود.
7. برای چند پایگاه دادهٔ نسخه 1، آزمون ارتقا وجود نداشت؛ چون migration هم تعریف نشده است.
8. آزمون‌های Qwen و آزمون‌های قراردادی JSON نباید جایگزین آزمون قطعی تصمیم‌گیری و حفظ شواهد شوند.

## 6. مسیرهای اجرایی اصلی

### پیام مستقیم
\`MainActivity\` → انتخاب Local/HTTP \`ModelProvider\` → ساخت زمینهٔ پروژه از حافظه و اسناد → \`stream\` → تشخیص الگوی legacy \`TESLTEC_TOOL_CALL:\` → \`ToolRegistry.execute\` → تأیید/حسابرسی → ارسال نتیجه به مدل → ذخیرهٔ گفتگو و تاریخچه.

### هماهنگی چنددستیار
\`MainActivity\` → تلاش برای plan JSON از مدل → \`StructuredPlanParser\` → fallback به \`AssistantCoordinator.plan\` → اجرای متوالی مراحل با provider در MainActivity → \`recordOutput/contextFor/progress\` → synthesis → ثبت \`AssistantRunStore\`.

### اسناد و دانش
ورود فایل → importer مربوطه و OCR PDF → \`ProjectDocumentStore\` رمز‌شده → \`ProjectKnowledgeContextBuilder\` → chunking و hybrid/lexical ranking → زمینهٔ پروژه در prompt. در خط مبنا، مقایسهٔ مستقل تاریخ نصب هنوز در این مسیر فراخوانی نمی‌شد.

## 7. فایل‌های مرحلهٔ اول و نقشهٔ مهاجرت

### فایل‌هایی که در اصلاح مرحلهٔ اول تغییر کرده‌اند
- \`core/src/main/java/ai/tesltec/core/knowledge/SourceDateComparison.kt\`
- \`core/src/test/java/ai/tesltec/core/knowledge/SourceDateComparisonTest.kt\`
- \`app/src/main/java/ai/tesltec/app/runtime/QwenEvidenceCheck.kt\`
- \`app/src/main/java/ai/tesltec/app/knowledge/ProjectKnowledgeContextBuilder.kt\`
- \`app/src/main/java/ai/tesltec/app/MainActivity.kt\`
- \`app/src/androidTest/java/ai/tesltec/app/runtime/SourceDateComparisonQwenTest.kt\`
- \`app/src/androidTest/java/ai/tesltec/app/runtime/DateExtractionAblationTest.kt\` (فقط تشخیص؛ نمونه‌های ablation محدود شدند، گیت‌های پذیرش حذف نشدند)
- \`app/src/androidTest/java/ai/tesltec/app/knowledge/ProjectKnowledgeContextBuilderInstrumentedTest.kt\`
- \`docs/PHASE1_QWEN_EVIDENCE_EVALUATION.md\`

هیچ ماژول یا پایگاه دادهٔ تازه‌ای برای مرحلهٔ اول ساخته نشده است. آزمون‌های پذیرش Qwen و قرارداد Evidence حفظ شده‌اند؛ آزمون‌های قطعی و آزمون استخراج منبع‌به‌منبع مکمل آن‌ها هستند. خروجی قطعی مقایسه علاوه بر prompt، در پاسخ نهایی و تاریخچهٔ مکالمه نیز درج می‌شود.

### نقشهٔ فایل‌های مراحل بعدی (فقط برنامه؛ هنوز تغییر نکنند)
| مرحله | فایل‌های اصلی محتمل |
|---|---|
| Model Gateway | \`core/.../model/ModelProvider.kt\`, \`HttpModelProvider.kt\`, \`app/.../LocalModelProvider.kt\` و آزمون‌های قرارداد/استریم؛ سازگاری قبلی حفظ شود. |
| Workflow Engine | \`MainActivity.kt\`, \`AssistantCoordinator.kt\`, \`AssistantRunStore.kt\` و تست‌های coordinator/history؛ انتقال تدریجی بدون حذف مسیر قدیمی. |
| Tool/MCP | \`ToolContract.kt\`, \`McpServerManager.kt\`, \`MainActivity.kt\`, \`ToolAuditStore.kt\` و تست‌های ابزار؛ هیچ اجرای خارج از Registry مجاز نشود. |
| Project/Knowledge | \`ProjectKnowledgeContextBuilder.kt\`, \`ProjectDocumentStore\`, \`EncryptedProjectMemoryStore\` و تست‌های migration/isolations؛ قبل از تغییر schema طرح migration لازم است. |
| UX | \`MainActivity.kt\` و Composableهای فعلی؛ استخراج تدریجی صفحات، بدون حذف قابلیت. |
| Runtime | \`LocalModelProvider.kt\`, JNI و آزمون‌های Android؛ پذیرش واقعی ARM64 جدا از Emulator. |

## 8. محدودیت‌های این ممیزی
- این ممیزی روی GitHub tree و فایل‌های شاخهٔ main انجام شد؛ مخزن ZIP دانلود یا بررسی نشد.
- هیچ تغییری در مرحلهٔ صفر روی کد اعمال نشده است.
- نتیجهٔ CI پس از commit جدید باید جداگانه بررسی شود؛ commit بودن تغییر به‌معنی قبولی CI نیست.

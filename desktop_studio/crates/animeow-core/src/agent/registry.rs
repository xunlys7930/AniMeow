use crate::agent::types::EnabledToolGroups;
use serde_json::{json, Value};
use sha2::{Digest, Sha256};

pub const ARTIFACT_SPILL_THRESHOLD_CHARS: usize = 16_000;
pub const ARTIFACT_PREVIEW_CHARS: usize = 2_400;

pub fn tool_meta(name: &str) -> (&'static str, &'static str) {
    match name {
        "read_tool_artifact" => ("翻阅溢写完整结果", "core"),
        "load_skill" => ("加载追番技能规程", "core"),
        "recall_memories" => ("检索归档长期记忆", "memory"),
        "mcp_list_tools" => ("发现外部 MCP 工具", "mcp"),
        "mcp_call_tool" => ("调用外部 MCP 工具", "mcp"),
        "get_library_overview" => ("读取藏品库总览", "read"),
        "query_library" => ("检索藏品库", "read"),
        "read_library_page" => ("按作品翻阅藏品清单", "read"),
        "get_proposal_status" => ("核对提案当前状态", "read"),
        "get_work_detail" => ("查看作品详情", "read"),
        "find_external_id_usage" => ("反查外部条目占用", "read"),
        "get_runtime_stats" => ("查看会话运行与缓存统计", "read"),
        "list_taxonomy" => ("查看系列/标签/角色/状态", "read"),
        "run_library_diagnostics" => ("扫描待整理数据", "read"),
        "query_app_knowledge" => ("查阅软件设置与手册", "read"),
        "list_assistant_configs" => ("查看当前人设/记忆/快捷指令", "read"),
        "inspect_import_file" => ("解析本地表格与生成体检卡", "read"),
        "prepare_import_dry_run" => ("执行导入映射与去重预演", "read"),
        "search_remote_catalog" => ("在线检索番剧/游戏/角色", "online"),
        "search_remote_catalog_batch" => ("批量在线检索结果", "online"),
        "get_discovery_feed" => ("拉取发现页新番与榜单", "online"),
        "web_search" => ("全网联网搜索", "online"),
        "fetch_webpage" => ("阅读指定网页正文", "online"),
        "$web_search" => ("服务商内置联网搜索", "online"),
        "navigate_ui" => ("跳转界面/打开面板", "ui"),
        "apply_library_filter" => ("应用藏品库筛选", "ui"),
        "focus_canvas" => ("聚焦关系画布", "ui"),
        "update_desktop_settings" => ("调整桌面端设置", "ui"),
        "propose_persona_mutations" => ("生成自定义人设变更方案", "ui"),
        "propose_command_mutations" => ("生成快捷指令变更方案", "ui"),
        "propose_work_mutations" => ("生成作品变更提案", "write"),
        "propose_series_mutations" => ("生成系列整理提案", "write"),
        "propose_tag_mutations" => ("生成标签整理提案", "write"),
        "propose_character_mutations" => ("生成角色与关系提案", "write"),
        "propose_merge_duplicates" => ("生成重复合并提案", "write"),
        "cancel_proposal" => ("撤回待确认提案", "write"),
        "update_user_memory" => ("更新个人偏好记忆", "memory"),
        "propose_memory_optimization" => ("生成记忆整理优化方案", "memory"),
        _ => ("调用工具", "other"),
    }
}

/// 纯角色陪伴模式允许暴露与执行的工具白名单：
/// 默认（allow_library_read = false）仅开放记忆读取与更新；
/// 仅当用户显式允许读取藏品库时，才额外开放只读查库与实体查阅工具。
pub fn is_tool_allowed_in_pure_roleplay(name: &str, allow_library_read: bool) -> bool {
    if matches!(name, "recall_memories" | "update_user_memory") {
        return true;
    }
    if allow_library_read {
        return matches!(
            name,
            "read_tool_artifact"
                | "get_library_overview"
                | "query_library"
                | "read_library_page"
                | "get_work_detail"
                | "list_taxonomy"
        );
    }
    false
}

/// 严格 Prefix-Cache 稳定工具表：
/// 跨轮次保持完全确定的工具集合与顺序（绝不在单轮中途动态增删工具导致服务端 KV Cache 击穿）；
/// 外部 MCP 扩展仅暴露 2 个极轻懒加载元工具，绝不撑爆工具 Schema！
pub fn build_stable_tool_schemas(
    enabled: &EnabledToolGroups,
    has_enabled_mcp: bool,
    enable_deepseek_web_tools: bool,
) -> Vec<Value> {
    let mut schemas = Vec::<Value>::new();

    // 核心元工具（Artifact 回读 + 渐进式 Skill 加载）
    schemas.push(fn_schema(
        "read_tool_artifact",
        "回读已溢写或压缩归档的对话原文与工具输出字符片段（art_...），不能取得藏品查询的下一页。藏品清单使用 read_library_page。",
        json!({
            "type": "object",
            "properties": {
                "artifact_id": { "type": "string" },
                "offset": { "type": "integer" },
                "limit": { "type": "integer" }
            },
            "required": ["artifact_id"]
        }),
    ));
    schemas.push(fn_schema(
        "load_skill",
        "按需加载指定追番技能（如 /整理、/推番、/防剧透、/建关系、/调设置 或自定义技能）的完整操作规程",
        json!({
            "type": "object",
            "properties": {
                "name": { "type": "string", "description": "技能指令名或标题" }
            },
            "required": ["name"]
        }),
    ));

    if enabled.read {
        schemas.push(fn_schema(
            "get_library_overview",
            "获取藏品库整体统计摘要（总数、载体/状态/评分分布、完整可用状态列表含 0 条使用的用户自定义状态、高频标签 Top20、待整理系列与重复数）",
            json!({ "type": "object", "properties": {} }),
        ));
        schemas.push(fn_schema(
            "query_library",
            "按条件检索本地藏品。全量、逐条核查或 CSV 时传 complete=true 保存快照。需要逐条分析时使用 read_library_page。普通查询按 nextOffset 翻页。keywords 批量核对候选是否在库。",
            json!({
                "type": "object",
                "properties": {
                    "keyword": { "type": "string", "description": "单个作品名/原名/制作组/标签关键词" },
                    "keywords": {
                        "type": "array",
                        "items": { "type": "string" },
                        "description": "批量核查最多 30 个作品名是否已在藏品库中（推番避雷必用，一次查完不要循环调用！）"
                    },
                    "kind": { "type": "string", "enum": ["all", "anime", "book", "game", "audio"] },
                    "status": { "type": "string", "description": "如 在看/看完/想看/搁置/弃坑" },
                    "series": { "type": "string", "description": "所属系列关键词" },
                    "unassigned_series": { "type": "boolean", "description": "是否仅查未归入系列的作品" },
                    "tag": { "type": "string" },
                    "min_score": { "type": "number" },
                    "max_score": { "type": "number" },
                    "score_source": { "type": "string", "enum": ["user", "suspected_external"], "description": "按评分来源筛选已评分条目：suspected_external 筛出与外部公开分几乎一致、疑似历史导入的评分；user 筛出用户本人打分" },
                    "progress_total_unknown": { "type": "boolean", "description": "筛选总数未知的动画、书籍及音声。按时长记录的游戏不在范围内。" },
                    "missing_score": { "type": "boolean", "description": "为 true 时仅筛选尚未填写个人评分的作品" },
                    "has_characters": { "type": "boolean", "description": "按是否已关联角色筛选动画或书籍。返回项的 characterCount 是已关联数量。" },
                    "missing_tags": { "type": "boolean", "description": "为 true 时仅筛选尚未打任何标签的作品" },
                    "missing_release_date": { "type": "boolean", "description": "为 true 时仅筛选发售/开播日期为空的作品" },
                    "missing_cover": { "type": "boolean", "description": "为 true 时仅筛选缺少有效封面的作品" },
                    "incomplete_metadata": { "type": "boolean", "description": "为 true 时筛选缺失任一核心元数据（默认封面/日期/标签，可用 incomplete_fields 自定义）的骨架记录" },
                    "incomplete_fields": {
                        "type": "array",
                        "items": { "type": "string", "enum": ["cover", "release_date", "tags", "score", "studio", "external_id", "total_episodes"] },
                        "description": "与 incomplete_metadata=true 联用，指定必填字段集"
                    },
                    "missing_external_id": { "type": "boolean", "description": "为 true 时筛选尚未绑定任何外部条目 ID 的作品（与 missing_external_source 互斥）" },
                    "missing_external_source": { "type": "string", "enum": ["bangumi", "vndb", "dlsite"], "description": "按指定外部来源筛选未绑定作品：bangumi 仅筛动画与书籍（或显式指定 kind=game 查游戏），vndb 仅筛游戏，dlsite 仅筛音声；与 missing_external_id 互斥" },
                    "sort": { "type": "string", "enum": ["recent", "score_desc", "score_asc", "public_score_desc", "title"], "description": "score_* 按个人评分；public_score_desc 按库中已有的公开评分排序，缺分排末尾。" },
                    "complete": { "type": "boolean", "description": "本地生成可查看和导出的清单，省略 limit 则取全部。生成清单不等于逐条核验。" },
                    "limit": { "type": "integer", "description": "普通查询的单页条数 1~30，完整清单模式下是用户明确指定的最大条数" },
                    "offset": { "type": "integer" }
                }
            }),
        ));
        schemas.push(fn_schema(
            "read_library_page",
            "按作品记录读取当前对话的保存清单（含原名、外部绑定、进度单位与形态）。按下一页游标继续，不能把读取数说成外部核验数。大清单扫描片名/系列/外链时可传 compact=true 显著节省上下文。",
            json!({"type":"object","properties":{
                "result_id":{"type":"string"},
                "offset":{"type":"integer"},
                "limit":{"type":"integer","description":"普通模式每页最多 30 条，compact=true 模式默认 60 条、最多 65 条（按 60 步进翻页不会中途截断）；仅抽样核对或取单条 ID 试探时优先传小值（如 3~5）"},
                "compact":{"type":"boolean","description":"为 true 时返回精简字段（省略标签/时间戳/空值等），显著减少大清单翻页 Token 消耗"}
            },"required":["result_id"]}),
        ));
        schemas.push(fn_schema(
            "get_proposal_status",
            "核对当前对话的提案状态（含实际已执行项回执、appliedIndices、分页明细与新建系列 ID）。回答是否生效前使用此工具。省略 ID 时返回最近十项。",
            json!({"type":"object","properties":{
                "proposal_id":{"type":"string"},
                "offset":{"type":"integer","description":"查询单个提案明细时的分页偏移（默认 0，已执行项优先排前）"},
                "limit":{"type":"integer","description":"单页返回条目数 1~100，默认 50"}
            }}),
        ));
        schemas.push(fn_schema(
            "get_work_detail",
            "读取单部或批量（work_ids 最多 30 部）作品档案，含原名、精确进度与单位、作品形态、标签、系列、外部ID、出场角色、短评/长评；传 include_deleted=true 可查回收站条目。",
            json!({
                "type": "object",
                "properties": {
                    "work_id": { "type": "integer", "description": "单部作品 ID" },
                    "work_ids": {
                        "type": "array",
                        "items": { "type": "integer" },
                        "description": "批量查询最多 30 部作品详情（与 work_id 二选一）"
                    },
                    "kind": { "type": "string", "enum": ["anime", "book", "game", "audio"] },
                    "title_keyword": { "type": "string", "description": "不知道 work_id 时用片名搜索" },
                    "include_review": { "type": "boolean", "description": "是否读取长评全文，默认 false 省 token" },
                    "include_deleted": { "type": "boolean", "description": "为 true 时允许查询回收站中的软删除作品" },
                    "probe_cover": { "type": "boolean", "description": "是否联网探测未缓存的远程封面可用性，默认 false（本地秒返不阻塞）；仅排查封面是否破图时传 true" }
                }
            }),
        ));
        schemas.push(fn_schema(
            "find_external_id_usage",
            "按外部来源 ID（支持单个或最多 30 个批量）反查本地占用方，自动覆盖在库与回收站软删除条目，用于排查绑定冲突。",
            json!({
                "type": "object",
                "properties": {
                    "source": { "type": "string", "enum": ["bangumi", "vndb", "dlsite"], "description": "可选，省略时检索全部来源" },
                    "external_id": { "type": "string", "description": "单个外部条目 ID（如 Bangumi 数字 ID、VNDB v123、DLsite RJ 号）" },
                    "external_ids": {
                        "type": "array",
                        "items": { "type": "string" },
                        "description": "批量反查最多 30 个外部条目 ID"
                    }
                }
            }),
        ));
        schemas.push(fn_schema(
            "get_runtime_stats",
            "查看当前会话的运行轮次、工具调用次数与输出字符分布、估算上下文占用及服务端缓存命中率，便于决定批量查询与核实节奏。",
            json!({ "type": "object", "properties": {} }),
        ));
        schemas.push(fn_schema(
            "list_taxonomy",
            "分页查询系列、标签、角色资料摘要或可用观看/阅读状态列表（含 0 条使用的用户自定义状态）。角色结果包含本地头像地址 imageUrl、hasImage、简介、长评是否存在以及关联作品的声优。",
            json!({
                "type": "object",
                "properties": {
                    "entity": { "type": "string", "enum": ["series", "tag", "character", "status"] },
                    "keyword": { "type": "string" },
                    "limit": { "type": "integer", "description": "series/tag/status 最高 80，character 最高 30，默认 25" },
                    "offset": { "type": "integer" },
                    "relation_limit": { "type": "integer", "description": "entity=character 时每名角色最多返回的关系条数（默认 15，最高 50）" },
                    "work_limit": { "type": "integer", "description": "entity=character 时每名角色最多返回的关联作品条数（默认 10，最高 30）" }
                },
                "required": ["entity"]
            }),
        ));
        schemas.push(fn_schema(
            "run_library_diagnostics",
            "运行桌面端内置诊断算法，扫描待归并同系列、疑似重复条目、0 使用孤立标签、全库封面分布与磁盘占用(covers)、以及存量非常规日期格式(dates，只报不改)",
            json!({
                "type": "object",
                "properties": {
                    "scope": { "type": "string", "enum": ["all", "series", "duplicates", "unused_tags", "covers", "dates"] },
                    "offset": { "type": "integer", "description": "继续读取的位置，分页时请指定 scope" }
                }
            }),
        ));
        schemas.push(fn_schema(
            "query_app_knowledge",
            "查询当前版本追番喵桌面端的全部设置项说明、合法取值、功能操作路径与用户当前实时设置值",
            json!({
                "type": "object",
                "properties": {
                    "topic": { "type": "string", "description": "关键词，如 超分/主题/同步/画布/快捷键/备份" },
                    "include_current_settings": { "type": "boolean" }
                }
            }),
        ));
        schemas.push(fn_schema(
            "list_assistant_configs",
            "查看当前自定义人设、快捷指令和长期记忆。修改非当前激活人设前请传入 persona_id 或 include_full_prompt=true 获取完整 systemPrompt。",
            json!({
                "type": "object",
                "properties": {
                    "scope": { "type": "string", "enum": ["all", "personas", "commands", "memories"], "description": "默认 all" },
                    "persona_id": { "type": "string", "description": "可选：指定自定义人设 ID 时返回未截断的完整 systemPrompt 与头像地址" },
                    "include_full_prompt": { "type": "boolean", "description": "可选：为 true 时返回全部人设完整 systemPrompt 与指令完整 promptTemplate" }
                }
            }),
        ));
        schemas.push(fn_schema(
            "inspect_import_file",
            "本地解析大文件（.xlsx/.xls/.docx/.csv/.tsv/.json/.md/.txt）并落盘为持久化 file_id，仅返回精简体检卡（表头、列值分布、前15行与尾5行样本）；也可用 file_id 回查体检卡或分页读取指定原始行。",
            json!({
                "type": "object",
                "properties": {
                    "file_path": { "type": "string", "description": "本地文件绝对路径（首次解析时传入）" },
                    "sheet_name": { "type": "string", "description": "可选，指定 Excel 工作表名；省略则自动选数据最多的工作表" },
                    "file_id": { "type": "string", "description": "已落盘的文件句柄（回查体检卡或分页读原始行时传入）" },
                    "offset": { "type": "integer", "description": "分页起始偏移（与 file_id 配合）" },
                    "limit": { "type": "integer", "description": "分页条数，默认 30，上限 100" },
                    "row_indices": { "type": "array", "items": { "type": "integer" }, "description": "精确读取指定的 1-based 原表行号（用于核对边缘行）" }
                }
            }),
        ));
        schemas.push(fn_schema(
            "prepare_import_dry_run",
            "基于声明式映射规则（rules）在 Rust 本地对全量导入行做毫秒级归一化与全库去重比对，生成持久化 import_job_id 并返回四类统计（新增/冲突/待确认/异常）及抽样；也可对已有 import_job_id 提交边缘行裁决 overrides 重跑或按分类分页查看明细。",
            json!({
                "type": "object",
                "properties": {
                    "file_id": { "type": "string", "description": "已解析的文件句柄（新建 Dry-Run 时必传）" },
                    "rules": {
                        "type": "object",
                        "description": "声明式映射规则：title_column 必填，可选 kind/kind_column/kind_synonyms/status_column/status_synonyms/progress_column/progress_regex/score_column/clear_score_on_empty/tags_column/notes_column/release_date_column/external_id_column/conflict_strategy",
                        "properties": {
                            "kind": { "type": "string", "enum": ["auto", "anime", "book", "game", "audio"] },
                            "title_column": { "type": "string" },
                            "original_title_column": { "type": "string" },
                            "kind_column": { "type": "string" },
                            "kind_synonyms": { "type": "object" },
                            "status_column": { "type": "string" },
                            "status_synonyms": { "type": "object" },
                            "progress_column": { "type": "string" },
                            "progress_regex": { "type": "string" },
                            "score_column": { "type": "string" },
                            "clear_score_on_empty": { "type": "boolean" },
                            "tags_column": { "type": "string" },
                            "notes_column": { "type": "string" },
                            "release_date_column": { "type": "string" },
                            "external_id_column": { "type": "string" },
                            "conflict_strategy": { "type": "string", "enum": ["skip_existing", "fill_missing", "overwrite_non_user", "prefer_import"] }
                        },
                        "required": ["title_column"]
                    },
                    "import_job_id": { "type": "string", "description": "已有导入预演任务句柄（提交边缘行裁决或分页查看时传入）" },
                    "overrides": {
                        "type": "array",
                        "description": "边缘行裁决表：按 row_index 指定 action(apply/skip/force_new/bind_work_id) 与修正字段",
                        "items": {
                            "type": "object",
                            "properties": {
                                "row_index": { "type": "integer" },
                                "action": { "type": "string", "enum": ["apply", "skip", "force_new", "bind_work_id"] },
                                "title": { "type": "string" },
                                "original_title": { "type": "string" },
                                "kind": { "type": "string" },
                                "status": { "type": "string" },
                                "progress": { "type": "integer" },
                                "score": { "type": "integer" },
                                "notes": { "type": "string" },
                                "matched_work_id": { "type": "integer" }
                            },
                            "required": ["row_index"]
                        }
                    },
                    "category": { "type": "string", "enum": ["all", "new", "conflict", "ambiguous", "error"], "description": "分页查看明细时的分类过滤" },
                    "offset": { "type": "integer" },
                    "limit": { "type": "integer" }
                }
            }),
        ));
    }

    if enabled.online {
        schemas.push(fn_schema(
            "search_remote_catalog",
            "在线检索作品、角色或放送表。批量检索新作品（1~30 个关键词）传 keywords；排查藏品库已绑定 Bangumi 作品遗漏的前作/续作/番外/剧场版时，先调 query_library(complete=true) 再传 relations_result_id（不传 offset 时自动创建可续跑任务 relationsJobId，续扫直接传 relations_job_id；仅查续集/前传传 relation_scope=\"sequel_prequel\"，含番外/衍生传 \"mainline\"，support 系列级 exclude_statuses）；核实尚未绑定 Bangumi 的库内动画或书籍（必须先用 query_library(missing_external_source=\"bangumi\", complete=true) 筛出未绑定清单，严禁对全库或已绑定条目重跑核实）可传 result_id、已有 verify_job_id、work_ids 或单部 work_id + kind。剧场版、OVA 等不会因集数相同而加分。若要按已绑定 Bangumi 批量对齐/修改标题，请直接调用 navigate_ui(target=\"maintenance\", section=\"title_align\") 打开确定性标题对齐工具。批量查清单的 Bangumi 公开分传 score_result_id。拉取作品角色表传 source=\"character\" + bangumi_subject_id。",
            json!({
                "type": "object",
                "properties": {
                    "source": { "type": "string", "enum": ["bangumi", "book", "game", "character", "calendar"] },
                    "keyword": { "type": "string", "description": "单个关键词（与 keywords 互斥）；与 bangumi_subject_id 同传时在作品角色表内过滤角色名或声优" },
                    "keywords": {
                        "type": "array",
                        "items": { "type": "string" },
                        "description": "批量检索 1~30 个关键词（仅支持 source=bangumi/book/game，与 keyword 互斥）；受控并发按输入顺序返回精简候选，完整候选详情自动落盘为 artifactId。"
                    },
                    "result_id": { "type": "string", "description": "仅用于给 missing_external_source=\"bangumi\" 筛选出的未绑定动画/书籍清单创建可续跑核实任务并跑首批（严禁传入全库或已绑定清单）" },
                    "relations_result_id": { "type": "string", "description": "与 source=\"bangumi\" 同传，对当前对话保存的藏品清单启动关联缺口扫描（首次不传 offset 时自动创建可续跑任务并返回 relationsJobId，全部扫完后一次性返回全局去重遗漏清单）。" },
                    "relations_job_id": { "type": "string", "description": "继续执行已创建的关联缺口扫描任务（rjob_...），支持配合 batch_action=\"retry_failed\" 仅重试失败项。" },
                    "exclude_statuses": {
                        "type": "array",
                        "items": { "type": "string" },
                        "description": "与 relations_result_id 同传，指定需按系列级传播排除的来源作品状态（如 [\"弃坑\"]）；同系列任意作品处于该状态时自动归入排除计数。"
                    },
                    "include_excluded_details": {
                        "type": "boolean",
                        "description": "与 relations_result_id / relations_job_id 同传：是否展开被排除状态系列的漏网清单明细（默认 false 仅返回计数以节省上下文）。"
                    },
                    "relation_scope": { "type": "string", "enum": ["sequel_prequel", "mainline", "all"], "description": "与 relations_result_id 同传：sequel_prequel 仅扫描前传/续集/主线故事（查续集前传首选）；mainline（默认）包含番外篇/衍生；all 扫描同载体全部关联。" },
                    "target_kind": { "type": "string", "enum": ["same", "anime", "book"], "description": "与 relations_result_id 同传：过滤关联目标载体，默认 same（与来源作品载体一致）。" },
                    "score_result_id": { "type": "string", "description": "与 source=bangumi 同传，按已绑定编号批量查当前对话清单里的公开分；按 nextOffset 翻页，每页按分数降序。返回未绑定、无评分和读取失败数。" },
                    "verify_job_id": { "type": "string", "description": "继续执行已有可续跑核实任务（vjob_...）的下一批或重试失败项" },
                    "batch_action": { "type": "string", "enum": ["start", "continue", "retry_failed"], "description": "配合 verify_job_id 或 relations_job_id 使用：continue 继续下一批，retry_failed 仅重试失败项" },
                    "batch_size": { "type": "integer", "description": "每批条数：核实任务 1~50（默认 30）；关联扫描任务 1~200（默认 150）" },
                    "work_id": { "type": "integer", "description": "核实库内单部作品时填写该作品 ID（与 work_ids 互斥）" },
                    "work_ids": {
                        "type": "array",
                        "items": { "type": "integer" },
                        "description": "批量核实库内 1~50 部未绑定外部来源的动画或书籍作品 ID 数组（与 work_id 互斥，超出 50 将报错）。若返回 VERIFY_RESULT_SAVE_FAILED，请重试本批。"
                    },
                    "kind": { "type": "string", "enum": ["anime", "live_action", "book"], "description": "通过 keyword 或 keywords 搜索真人影视用 live_action，仅支持检索。填写 work_id 或 work_ids 时必需；传 result_id 时可选（默认 all）" },
                    "compact": { "type": "boolean", "description": "核实默认紧凑输出。单部设 false 时，唯一匹配或已有绑定的条目附 detail（标签、封面、简介、角色摘要）；批量设 false 时展开核实证据。" },
                    "max_candidates": { "type": "integer", "description": "可选：限制每部返回的候选数 1~8（精确匹配时默认精简）" },
                    "bangumi_subject_id": { "type": "integer", "description": "source=character 时按 Bangumi 作品 ID 拉取整部作品出场角色（已按主角/主要角色优先排序）" },
                    "offset": { "type": "integer", "description": "单关键词 bangumi/book 检索、作品角色表或 score_result_id 的分页偏移（默认 0）" },
                    "limit": { "type": "integer", "description": "角色表和公开分默认 30、最高 50；全局搜角色默认 15、最高 30。" },
                    "day": { "type": "integer", "description": "source=calendar 时可选星期 1~7" }
                },
                "required": ["source"]
            }),
        ));
        schemas.push(fn_schema(
            "get_discovery_feed",
            "拉取追番喵自有发现页榜单（全模型免费通用）：当季新番、下季即将开播、热门榜单、高分口碑榜，支持按动画/书籍/游戏与标签筛选。单次查询若返回 TOOL_TIMEOUT，可缩小查询范围或使用已取得的结果。",
            json!({
                "type": "object",
                "properties": {
                    "kind": { "type": "string", "enum": ["anime", "book", "game"], "description": "默认 anime" },
                    "feed": { "type": "string", "enum": ["seasonal", "upcoming", "popular", "ranking"], "description": "seasonal=当季/指定季度新番, upcoming=下季即将开播, popular=热门推荐, ranking=口碑高分榜" },
                    "sort": { "type": "string", "enum": ["heat", "score", "rank", "date"] },
                    "year": { "type": "integer", "description": "可选年份（feed=seasonal 时有效，默认当前年）" },
                    "month": { "type": "integer", "description": "可选季度首月 1/4/7/10（feed=seasonal 时有效，默认当前季）" },
                    "tag": { "type": "string", "description": "可选题材标签，如 百合/悬疑/轻小说" },
                    "query": { "type": "string", "description": "可选关键词过滤" },
                    "page": { "type": "integer", "description": "页码，默认 1" },
                    "limit": { "type": "integer", "description": "本次最多返回 1~24 条，默认整页。缩小后用 nextPage 与 nextOffset 继续。" },
                    "offset": { "type": "integer", "description": "当前页内偏移，默认 0；继续时传上次 nextOffset。" },
                    "compact": { "type": "boolean", "description": "设 true 省略简介，查排名或评分时使用。" }
                }
            }),
        ));
        if enable_deepseek_web_tools {
            schemas.push(fn_schema(
                "web_search",
                "调用 DeepSeek 官方全网搜索，查证最新定档公告、轻小说/漫画最新出版卷数、制作组访谈或泛全网口碑（支持 site:、-site:、after:、before: 语法；查番剧/榜单优先用 get_discovery_feed 或 search_remote_catalog）",
                json!({
                    "type": "object",
                    "properties": {
                        "query": { "type": "string", "description": "精准搜索关键词" },
                        "count": { "type": "integer", "description": "返回结果条数 1~10，默认 5" }
                    },
                    "required": ["query"]
                }),
            ));
            schemas.push(fn_schema(
                "fetch_webpage",
                "调用 DeepSeek 官方网页抓取，阅读指定公开网页（如百科/出版社/新闻页）的干净正文 Markdown 以核实权威细节",
                json!({
                    "type": "object",
                    "properties": {
                        "url": { "type": "string", "description": "完整的 http:// 或 https:// 公开网页地址" }
                    },
                    "required": ["url"]
                }),
            ));
        }
    }

    if enabled.ui {
        schemas.push(fn_schema(
            "navigate_ui",
            "操控软件界面：切换主工作台 Tab、子视图，或打开设置/手册/查重/系列/标签/角色管理/同步弹窗",
            json!({
                "type": "object",
                "properties": {
                    "target": { "type": "string", "enum": ["tab", "settings", "manual", "maintenance", "series_mgr", "tag_mgr", "character_mgr", "sync", "quick_capture"] },
                    "tab": { "type": "string", "enum": ["curator", "calendar", "player", "companion", "universe", "vault", "yearbook"] },
                    "sub_view": { "type": "string", "enum": ["table", "kanban", "shelf"] },
                    "section": { "type": "string", "description": "settings 分区：appearance/system/shortcuts/playback/sync/storage；maintenance 分区：title_align/duplicates/series/series_manage/tags_manage/characters_manage/trash/csv" }
                },
                "required": ["target"]
            }),
        ));
        schemas.push(fn_schema(
            "apply_library_filter",
            "在藏品库主界面应用筛选条件（关键词/载体/状态/系列/标签），或直接选中某部作品打开详情抽屉",
            json!({
                "type": "object",
                "properties": {
                    "clear": { "type": "boolean" },
                    "keyword": { "type": "string" },
                    "kind": { "type": "string", "enum": ["all", "anime", "book", "game", "audio"] },
                    "status": { "type": "string" },
                    "series": { "type": "string" },
                    "tag": { "type": "string" },
                    "select_work_id": { "type": "integer" },
                    "select_work_kind": { "type": "string", "enum": ["anime", "book", "game", "audio"] },
                    "open_inspector": { "type": "boolean", "description": "指定作品时默认打开详情抽屉，设为 false 时只定位作品。" }
                }
            }),
        ));
        schemas.push(fn_schema(
            "focus_canvas",
            "跳转到关系画布并切换模式，同时聚焦到指定作品或角色节点",
            json!({
                "type": "object",
                "properties": {
                    "mode": { "type": "string", "enum": ["all", "series", "characters"] },
                    "work_id": { "type": "integer" },
                    "work_kind": { "type": "string", "enum": ["anime", "book", "game", "audio"] },
                    "character_id": { "type": "integer" }
                },
                "required": ["mode"]
            }),
        ));
        schemas.push(fn_schema(
            "update_desktop_settings",
            "直接修改桌面端白名单偏好设置（附带一键撤销）。修改前建议先用 query_app_knowledge 核对取值。封面存放设置若保存失败，本次设置修改会返回错误。",
            json!({
                "type": "object",
                "properties": {
                    "patch": {
                        "type": "object",
                        "description": "键值对，如 { \"theme\": \"sakuga\", \"fontScale\": \"comfortable\", \"upscaleMode\": \"spatial\", \"closeToTray\": false }"
                    }
                },
                "required": ["patch"]
            }),
        ));
        schemas.push(fn_schema(
            "propose_persona_mutations",
            "提交自定义人设的新建、修改或删除确认方案（用户确认后生效，支持撤销；禁止改删内置人设）。执行 update 修改 system_prompt 前，若目标非当前激活人设，必须先调用 list_assistant_configs 获取完整原版提示词，严禁基于 preview 截断文本改写；生成角色卡 system_prompt 时仅包含人设与口吻设定，不要硬编码系统级「可用追番技能目录」。【mode 硬映射准则】用户要求创建「聊天卡」「角色卡」「扮演卡」时必须设为 mode=\"pure_roleplay\"；用户明确要求创建「助手卡」「管库助手」「策展官」时必须设为 mode=\"assistant_roleplay\"（保留完整查库、改库与提案能力）；严禁因为库里已有同角色的 pure_roleplay 卡片，就擅自把用户明确要求的“助手卡”降级为 pure_roleplay。当 mode=\"pure_roleplay\" 时：1) 默认仅保留 memory 工具组（allow_library_read=false），除非用户明确要求「能查我藏品库/能看我书架」，否则严禁开启 allow_library_read；若调研已查到用户对该作品的观看/阅读进度，请作为静态已知情报写入 system_prompt 或记忆；2) 强制关系图谱锚定：若 list_taxonomy 查到 relations，默认将 User 绑定为该角色在原作中最核心的第一顺位羁绊对象并直接设定专属称呼，严禁生成「除非对方明确表露身份，否则以普通搭档/下属的礼貌距离感交流」等防御性条款；3) 反洗白：傲娇/毒舌/反派/病娇/高冷等角色严禁添加「本质上很温柔、会给出可靠建议与高情商安抚」等心理咨询师补丁，关心只能通过嘴硬心软、别扭、虚张声势、转移话题体现，禁止说教；4) 必须使用第二人称（你是……）编写，篇幅严格控制在 300~500 字以内，固定使用【核心身份与对用户的称呼】【性格底色与反差】【说话口吻与绝对禁忌】三段短句模块；5) 末尾强制附加文风与旁白约束：保持原作媒介对话节奏，动作与神态旁白须用第三人称或括号短句「（……）」且严禁用第一人称「我」写旁白，严禁使用「嘴角勾起一抹弧度」「居高临下」「危险的冷笑」「目光如炬」等油腻网文套话，动作描写简短克制且禁止复读同一动作。当 mode=\"assistant_roleplay\" 时：同样严禁上述普通搭档/下属疏离条款与油腻网文套话，且必须在 system_prompt 中明确要求：在调用查库、改库、整理清单等工具并汇报结果时，保持角色自身的口吻与专属称呼进行业务播报，严禁在工具调用后退化成冷冰冰的通用 AI 客服腔。",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "reason": { "type": "string" },
                    "operations": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "action": { "type": "string", "enum": ["create", "update", "delete"] },
                                "id": { "type": "string", "description": "update/delete 时必填的自定义人设 ID" },
                                "name": { "type": "string" },
                                "summary": { "type": "string" },
                                "mode": { "type": "string", "enum": ["assistant_roleplay", "pure_roleplay"], "description": "硬映射：用户要「聊天卡/角色卡/扮演卡」必须传 pure_roleplay（默认仅保留 memory 组）；用户要「助手卡/管库助手/策展官」必须传 assistant_roleplay（保留查库/改库/提案能力）。严禁因库中已有同角色 pure_roleplay 卡而将助手卡降级。" },
                                "allow_library_read": { "type": "boolean", "description": "仅 pure_roleplay 模式生效，默认 false（仅保留 memory 组）。除非用户明确要求能查藏品库/书架，否则严禁设为 true；建卡阶段已查到的作品进度请静态写入 system_prompt 或初始记忆。" },
                                "system_prompt": { "type": "string", "description": "pure_roleplay 控制在 300~500 字内，按【核心身份与对用户的称呼】【性格底色与反差】【说话口吻与绝对禁忌】三模块编写；assistant_roleplay 须明确要求调用查库/改库工具并汇报结果时保持角色口吻与专属称呼，严禁退化成通用客服腔。两模式均禁止普通搭档/下属疏离条款、禁止油腻网文套话，且禁止混入系统技能目录。" },
                                "avatar_url": { "type": "string", "description": "可选；create 传入 linked_character_id 且留空时自动继承本地角色头像或关联作品封面" },
                                "linked_character_id": { "type": "integer" },
                                "linked_work_kind": { "type": "string" },
                                "linked_work_id": { "type": "integer" },
                                "anti_spoiler_work_lock": { "type": "boolean" },
                                "apply_to_current_session": { "type": "boolean", "description": "create 时是否立即切到当前对话" }
                            },
                            "required": ["action"]
                        }
                    }
                },
                "required": ["operations"]
            }),
        ));
        schemas.push(fn_schema(
            "propose_command_mutations",
            "提交自定义快捷指令的新建、修改或删除确认方案（必须由用户点击确认卡片后才生效，支持一键撤销；禁止修改或删除内置快捷指令）",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "reason": { "type": "string" },
                    "operations": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "action": { "type": "string", "enum": ["create", "update", "delete"] },
                                "id": { "type": "string", "description": "update/delete 时必填" },
                                "command": { "type": "string", "description": "如 /季度总结" },
                                "label": { "type": "string" },
                                "description": { "type": "string" },
                                "prompt_template": { "type": "string" },
                                "skill_guide": { "type": "string" },
                                "tool_scope": { "type": "array", "items": { "type": "string" } }
                            },
                            "required": ["action"]
                        }
                    }
                },
                "required": ["operations"]
            }),
        ));
    }

    if enabled.write {
        schemas.push(fn_schema(
            "propose_work_mutations",
            "提交作品变更提案（最多 500 项，支持撤销）：1) operations 逐项增删改；2) from_relations_job_id 零拷贝批量入库关联扫描遗漏作品；3) result_id + patch 批改；4) mode=\"bulk_bind\" 批量绑定；5) mode=\"rehydrate\" 仅填空值补全元数据；6) mode=\"migrate_covers_to_remote\" 将自动落盘本地封面替换为远程链接。",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "reason": { "type": "string" },
                    "from_relations_job_id": { "type": "string", "description": "推荐：直接传入已完成的关联缺口扫描任务 ID（rjob_...），零拷贝生成全部待新增遗漏作品提案（自动过滤已在库条目，免手抄 operations）" },
                    "status": { "type": "string", "description": "配合 from_relations_job_id 使用：批量新建作品的目标状态（如 想看/待处理，默认 想看）" },
                    "include_external_ids": {
                        "type": "array",
                        "items": { "type": "string" },
                        "description": "可选，配合 from_relations_job_id 使用：仅入库指定 Bangumi 条目 ID 白名单"
                    },
                    "exclude_external_ids": {
                        "type": "array",
                        "items": { "type": "string" },
                        "description": "可选，配合 from_relations_job_id 使用：排除总集篇或不需要的 Bangumi 条目 ID"
                    },
                    "include_excluded_status": {
                        "type": "boolean",
                        "description": "可选，配合 from_relations_job_id 使用：是否包含被 exclude_statuses 排除的条目（默认 false）"
                    },
                    "mode": { "type": "string", "enum": ["bulk_bind", "rehydrate", "migrate_covers_to_remote"], "description": "bulk_bind=批量绑定外部ID；rehydrate=按字段白名单只填空值回填元数据；migrate_covers_to_remote=将程序自动落盘的本地封面瘦身替换为探测可用的远程链接（自动排除用户手传封面）" },
                    "work_id": { "type": "integer", "description": "mode=rehydrate 或 migrate_covers_to_remote 单部操作时的作品 ID" },
                    "work_ids": {
                        "type": "array",
                        "items": { "type": "integer" },
                        "description": "mode=rehydrate 或 migrate_covers_to_remote 批量操作时的作品 ID 数组（最多 500 部）"
                    },
                    "kind": { "type": "string", "enum": ["anime", "book", "game", "audio"], "description": "可选指定载体防同号歧义" },
                    "fields": {
                        "type": "array",
                        "items": { "type": "string", "enum": ["cover", "release_date", "tags", "summary", "characters", "total_episodes", "workType", "mediaFormat", "studio", "original_title"] },
                        "description": "mode=rehydrate 字段白名单（硬约束：白名单外不读不写；仅填空值，绝不覆盖用户手填值）"
                    },
                    "cover_storage_policy": {
                        "type": "string",
                        "enum": ["remote", "local", "auto"],
                        "description": "mode=rehydrate 可选覆盖本次封面策略：remote/auto=远程探测通过直接存远程 URL，失败才落盘本地；local=强制落盘本地"
                    },
                    "filter_metadata_tags": {
                        "type": "boolean",
                        "description": "mode=rehydrate 回填标签时是否过滤形态/地区/改编/制作组类元数据标签（默认 true）"
                    },
                    "from_verify_ids": {
                        "type": "array",
                        "items": { "type": "string" },
                        "description": "推荐：直接传入 search_remote_catalog 批量核实返回的 verifyId 数组，免手抄所有 exact_match 绑定项"
                    },
                    "exclude_work_ids": {
                        "type": "array",
                        "items": { "type": "integer" },
                        "description": "可选：与 from_verify_ids 联用时排除指定 work_id"
                    },
                    "bindings": {
                        "type": "array",
                        "description": "bulk_bind 模式下的手动绑定数组（最多 500 项，可与 from_verify_ids 合并）",
                        "items": {
                            "type": "object",
                            "properties": {
                                "work_id": { "type": "integer" },
                                "kind": { "type": "string", "enum": ["anime", "book"] },
                                "external_source": { "type": "string", "enum": ["bangumi"] },
                                "external_id": { "type": "string", "description": "已核实有效的 Bangumi 数字条目 ID" },
                                "original_title": { "type": "string", "description": "可选：仅在本地原名为空时回填，不覆盖用户已填原名" },
                                "confidence": { "type": "number", "minimum": 0, "maximum": 1 }
                            },
                            "required": ["work_id", "kind", "external_id"]
                        }
                    },
                    "result_id": { "type": "string", "description": "本对话的完整藏品清单标识，用于 patch 批改或 mode=rehydrate 回填" },
                    "patch": {
                        "type": "object",
                        "properties": {
                            "status": { "type": "string", "description": "按载体指定状态，动画看完、游戏已玩、音声已听；混合清单只能用共同支持的状态（如 搁置/弃坑）" },
                            "personal_score": { "type": "number", "minimum": 0, "maximum": 10, "description": "0.1~10 分制（如 9.5）；传 0 或 null 可清空个人评分恢复为未评（不会记成 0 分）" },
                            "tags": { "type": "array", "items": { "type": "string" }, "description": "整组替换为此标签列表（与 add_tags/remove_tags 互斥）" },
                            "add_tags": { "type": "array", "items": { "type": "string" }, "description": "在保留每部作品原有标签的前提下追加指定标签（自动去重，无需改动的作品自动跳过）" },
                            "remove_tags": { "type": "array", "items": { "type": "string" }, "description": "从每部作品现有标签中移除指定标签（保留其余原标签）" }
                        }
                    },
                    "operations": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "action": { "type": "string", "enum": ["create", "update", "soft_delete"] },
                                "kind": { "type": "string", "enum": ["anime", "book", "game", "audio"] },
                                "work_id": { "type": "integer", "description": "更新和删除时同时传入 kind，编号可能与其他载体重复" },
                                "expected_title": { "type": "string", "description": "可选防误写校验：update/soft_delete 时核对目标作品标题，不符直接拒收并返回 TITLE_MISMATCH" },
                                "title": { "type": "string" },
                                "original_title": { "type": "string", "description": "update 模式下仅在本地原名为空时回填，不覆盖手工原名" },
                                "clear_original_title": { "type": "boolean", "description": "update 模式下设 true 可显式清空误填的原名（与非空 original_title 互斥，走用户确认）" },
                                "release_date": { "type": "string", "description": "create 与 update 模式均支持开播/发售日（YYYY-MM-DD / YYYY-MM / YYYY，update 传空字符串可清空）" },
                                "studio_or_circle": { "type": "string", "description": "制作公司/社团/开发者" },
                                "media_format": { "type": "string", "description": "作品形态（如 TV/剧场版/剧场版动画/OVA/OAD/WEB/总集篇/漫画/轻小说）" },
                                "mediaFormat": { "type": "string", "description": "media_format 的 camelCase 别名，create 与 update 均支持" },
                                "workType": { "type": "string", "description": "显式作品形态（剧场版/TV/OVA/OAD/WEB/总集篇等），create 与 update 均支持" },
                                "movieFormat": { "type": "boolean", "description": "是否为剧场版（true=剧场版，false=非剧场版），不可与 workType/mediaFormat 冲突" },
                                "synopsis": { "type": "string", "description": "作品简介" },
                                "series_name": { "type": "string", "description": "create 模式下可选直接归入的系列名称" },
                                "series_role": { "type": "string", "description": "create 模式下归入系列时的定位，如 第二季/续作" },
                                "cover_url": { "type": "string", "description": "封面链接或本地封面标记 animeow-cover://（update 传空字符串可清空）" },
                                "status": { "type": "string" },
                                "progress_primary": { "type": "integer", "description": "当前已看/已读进度（create 与 update 均支持，需满足 <= progress_total；书籍建议优先使用 book_volumes / book_chapters，传 progress_primary 时也会按形态/卷话轨自动路由）" },
                                "progress_total": { "type": "integer" },
                                "total_episodes": { "type": "integer" },
                                "book_volumes": { "type": "integer", "description": "仅书籍可用：已读卷数（小说优先使用）" },
                                "book_chapters": { "type": "integer", "description": "仅书籍可用：已读话数（漫画或按话追更书籍使用）" },
                                "personal_score": { "type": "number", "description": "0.1~10 分制（如 9.5）；update 模式下传 0 或 null 可清空个人评分恢复为未评（不会记成 0 分）" },
                                "memo": { "type": "string" },
                                "review": { "type": "string" },
                                "tags": { "type": "array", "items": { "type": "string" } },
                                "field_source": { "type": "string", "enum": ["user", "external", "inferred"], "description": "可选：标记写入字段来源，区分用户手填、外部事实与推断值" },
                                "external_source": { "type": "string", "description": "给未绑定的动画或书籍绑定或检索入库时传 bangumi，并同时给出已核对的 external_id" },
                                "external_id": { "type": "string", "description": "目标外部条目 ID。带入 create 时会自动拉取完整详情（封面默认经探测优先使用远程 HTTPS 链接，不可达时回落本地）" }
                            },
                            "required": ["action"]
                        }
                    }
                }
            }),
        ));
        schemas.push(fn_schema(
            "propose_series_mutations",
            "提交系列归类、重命名、合并、调整定位、移出成员或删除零成员系列的变更提案。assign_series 使用 targets 数组且每项可单独指定 role（如 第一季/续作/剧场版），也允许在同一提案内混用 assign_series 与 update_member_role；确认生效后可在 get_proposal_status 查看新建 seriesId。",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "reason": { "type": "string" },
                    "operations": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "action": { "type": "string", "enum": ["assign_series", "rename_series", "merge_series", "update_member_role", "remove_member", "delete_empty_series"] },
                                "series_name": { "type": "string", "description": "assign_series 必需：系列名称（不存在时确认后自动创建）" },
                                "series_role": { "type": "string", "description": "assign_series 可选默认定位（当 targets 项未单独指定 role 时生效）" },
                                "targets": {
                                    "type": "array",
                                    "description": "assign_series 推荐方式：成员数组，每项可自带 role（单部归入时也兼容顶层 work_id/kind）",
                                    "items": {
                                        "type": "object",
                                        "properties": {
                                            "kind": { "type": "string", "enum": ["anime", "book", "game", "audio"] },
                                            "work_id": { "type": "integer" },
                                            "role": { "type": "string", "description": "该成员在系列中的定位，如 第一季/续作/剧场版/外传/原作" }
                                        },
                                        "required": ["work_id"]
                                    }
                                },
                                "series_id": { "type": "integer", "description": "rename_series / remove_member / delete_empty_series 必需；update_member_role 可省略（自动按作品当前系列定位）" },
                                "source_series_id": { "type": "integer", "description": "merge_series 必需" },
                                "target_series_id": { "type": "integer", "description": "merge_series 必需" },
                                "new_name": { "type": "string", "description": "rename_series 必需" },
                                "work_id": { "type": "integer", "description": "update_member_role / remove_member 必需；assign_series 单部归入时也兼容" },
                                "kind": { "type": "string", "enum": ["anime", "book", "game", "audio"], "description": "update_member_role / remove_member 载体" },
                                "role": { "type": "string", "description": "update_member_role 定位文案（传空字符串表示清除定位）" }
                            },
                            "required": ["action"]
                        }
                    }
                },
                "required": ["operations"]
            }),
        ));
        schemas.push(fn_schema(
            "propose_tag_mutations",
            "提交标签重命名、同义合并、清理 0 使用标签或切换屏蔽的变更提案（用户确认后写入，清理 0 使用标签支持逐项勾选与一键撤销）。清理全部 0 使用标签只需传 1 条不带 tag_id 的 purge_unused_tags，系统会自动展开为逐条具名清单；也可传具体 tag_id 清理指定 0 使用标签（自动去重）。",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "reason": { "type": "string" },
                    "operations": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "action": { "type": "string", "enum": ["rename_tag", "merge_tags", "purge_unused_tags", "toggle_tag_blocked"] },
                                "tag_id": { "type": "integer", "description": "rename_tag / toggle_tag_blocked 必填；purge_unused_tags 可选（传则清理指定 0 使用标签，省略则自动展开全部 0 使用标签）" },
                                "source_tag_id": { "type": "integer" },
                                "target_tag_id": { "type": "integer" },
                                "new_name": { "type": "string" },
                                "blocked": { "type": "boolean" }
                            },
                            "required": ["action"]
                        }
                    }
                },
                "required": ["operations"]
            }),
        ));
        schemas.push(fn_schema(
            "propose_character_mutations",
            "提交角色建档、绑定/解除出场作品、建立/删除人物关系、删除角色或设置角色标签的提案（用户确认后写入，且全部支持一键撤销）。编辑已有角色、出场关联或已有关系时，省略的字段保留；需要清空文本时显式传空字符串。只补译名可传 action=upsert_character、id 和 name_cn。link_work / unlink_work 建议传 expected_title 防写错作品 ID，返回回执会列出 affectedWorks 真实作品名。",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "reason": { "type": "string" },
                    "operations": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "action": { "type": "string", "enum": ["upsert_character", "link_work", "unlink_work", "upsert_relation", "delete_relation", "delete_character", "set_tags"] },
                                "id": { "type": "integer" },
                                "bgm_id": { "type": "integer" },
                                "name": { "type": "string" },
                                "name_cn": { "type": "string" },
                                "image_url": { "type": "string" },
                                "summary": { "type": "string" },
                                "anime_id": { "type": "integer" },
                                "expected_title": { "type": "string", "description": "可选防误写校验：传作品标题关键词，与 anime_id 实际标题不符时拒收并返回 TITLE_MISMATCH" },
                                "character_id": { "type": "integer" },
                                "character_name": { "type": "string" },
                                "role_name": { "type": "string" },
                                "voice_actor": { "type": "string" },
                                "relation_id": { "type": "integer", "description": "delete_relation 可直接按关系 ID 删除，或传 source+target 匹配删除" },
                                "source_character_id": { "type": "integer" },
                                "target_character_id": { "type": "integer" },
                                "source_name": { "type": "string" },
                                "target_name": { "type": "string" },
                                "relation_type": { "type": "string" },
                                "note": { "type": "string" },
                                "tags": { "type": "array", "items": { "type": "string" } }
                            },
                            "required": ["action"]
                        }
                    }
                },
                "required": ["operations"]
            }),
        ));
        schemas.push(fn_schema(
            "propose_merge_duplicates",
            "提交疑似重复条目合并提案（用户确认后保留主条目并将多余项移入回收站）",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "reason": { "type": "string" },
                    "merges": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "kind": { "type": "string" },
                                "keep_id": { "type": "integer" },
                                "drop_ids": { "type": "array", "items": { "type": "integer" } }
                            },
                            "required": ["keep_id", "drop_ids"]
                        }
                    }
                },
                "required": ["merges"]
            }),
        ));
        schemas.push(fn_schema(
            "cancel_proposal",
            "主动撤回本会话中尚未被用户确认（pending）的变更提案。仅在发现刚提交的待确认提案存在笔误（如作品 ID 写错）时调用，不能撤销已确认落库的提案。",
            json!({
                "type": "object",
                "properties": {
                    "proposal_id": { "type": "string", "description": "待撤回提案的 proposalId" },
                    "reason": { "type": "string", "description": "撤回原因" }
                },
                "required": ["proposal_id"]
            }),
        ));
    }

    if enabled.memory {
        schemas.push(fn_schema(
            "recall_memories",
            "在本地单一数据源长期记忆库中按关键词、分类或层级检索记忆（支持中文意图同义识别与多词 AND 过滤；留空返回所选 tier 下的最新记忆，默认 tier=all 包含 core 与 archive）",
            json!({
                "type": "object",
                "properties": {
                    "query": { "type": "string", "description": "搜索关键词或自然问句；留空则返回当前 tier 下的最新记忆（默认 core+archive，若仅查归档请传 tier=archive）" },
                    "category": { "type": "string", "enum": ["all", "preference", "rating_rule", "spoiler_rule", "style", "avoid", "profile"] },
                    "tier": { "type": "string", "enum": ["all", "core", "archive"], "description": "层级过滤：all（默认，含 core+archive）、core（仅核心常驻）、archive（仅归档）" },
                    "match_mode": { "type": "string", "enum": ["and", "or"], "description": "多词匹配模式，默认 and（所有词元均须命中）" }
                }
            }),
        ));
        schemas.push(fn_schema(
            "update_user_memory",
            "记录或删除用户的长期口味、评分习惯或称呼偏好（tier=core 常驻，tier=archive 归档按需检索）。删除成功后返回已移除的记忆 ID。",
            json!({
                "type": "object",
                "properties": {
                    "action": { "type": "string", "enum": ["add", "delete"] },
                    "id": { "type": "string" },
                    "category": { "type": "string", "enum": ["preference", "rating_rule", "spoiler_rule", "style", "avoid", "profile"] },
                    "tier": { "type": "string", "enum": ["core", "archive"] },
                    "content": { "type": "string" }
                }
            }),
        ));
        schemas.push(fn_schema(
            "propose_memory_optimization",
            "提交长期记忆批量整理优化提案（支持合并重复、改写精简、切换常驻/归档层级与删重，由用户点击确认卡片后才生效并支持一键撤销）",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "reason": { "type": "string" },
                    "operations": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "action": { "type": "string", "enum": ["add", "update", "delete", "merge"] },
                                "id": { "type": "string", "description": "update/delete 时必填" },
                                "source_ids": { "type": "array", "items": { "type": "string" }, "description": "merge 时至少提供 2 条待合并记忆 ID" },
                                "category": { "type": "string", "enum": ["preference", "rating_rule", "spoiler_rule", "style", "avoid", "profile"] },
                                "tier": { "type": "string", "enum": ["core", "archive"] },
                                "enabled": { "type": "boolean" },
                                "content": { "type": "string" }
                            },
                            "required": ["action"]
                        }
                    }
                },
                "required": ["operations"]
            }),
        ));
    }

    if enabled.mcp && has_enabled_mcp {
        schemas.push(fn_schema(
            "mcp_list_tools",
            "发现已启用的外部扩展服务（MCP）及其可用工具清单与参数说明",
            json!({
                "type": "object",
                "properties": {
                    "server_name": { "type": "string", "description": "可选，指定单个 MCP 服务名" }
                }
            }),
        ));
        schemas.push(fn_schema(
            "mcp_call_tool",
            "调用外部 MCP Server 的指定工具。名称或说明表明会写入、无法从工具清单核对该工具，或当前策略要求确认时，先生成待用户确认的提案。外部结果会做防注入隔离。",
            json!({
                "type": "object",
                "properties": {
                    "server_name": { "type": "string" },
                    "tool_name": { "type": "string" },
                    "arguments": { "type": "object" }
                },
                "required": ["server_name", "tool_name"]
            }),
        ));
    }

    // 按工具名确定性排序，确保多组工具组合下的 JSON Schema 字节序列完全稳定
    schemas.sort_by(|a, b| {
        let na = a["function"]["name"].as_str().unwrap_or("");
        let nb = b["function"]["name"].as_str().unwrap_or("");
        na.cmp(nb)
    });

    schemas
}

fn fn_schema(name: &str, description: &str, parameters: Value) -> Value {
    json!({
        "type": "function",
        "function": {
            "name": name,
            "description": description,
            "parameters": parameters,
        }
    })
}

/// 生成规范化的 `(tool_name, args)` 签名，用于检测完全重复调用死循环
pub fn canonical_call_signature(name: &str, args: &Value) -> String {
    let serialized = serde_json::to_string(args).unwrap_or_default();
    let mut hasher = Sha256::new();
    hasher.update(name.as_bytes());
    hasher.update(b"::");
    hasher.update(serialized.as_bytes());
    hex::encode(hasher.finalize())
}

pub fn truncate_tool_output(raw: String) -> (String, bool) {
    let count = raw.chars().count();
    if count <= ARTIFACT_SPILL_THRESHOLD_CHARS {
        return (raw, false);
    }
    let kept: String = raw.chars().take(ARTIFACT_PREVIEW_CHARS).collect();
    (
        format!("{kept}\n... [输出过长已截断，原长 {count} 字符]"),
        true,
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stable_tool_schemas_are_sorted_deterministically_by_name() {
        let schemas = build_stable_tool_schemas(&EnabledToolGroups::default(), true, true);
        let names: Vec<&str> = schemas
            .iter()
            .filter_map(|s| s["function"]["name"].as_str())
            .collect();
        let mut sorted = names.clone();
        sorted.sort();
        assert_eq!(names, sorted);
        assert!(names.contains(&"list_assistant_configs"));
        assert!(names.contains(&"propose_persona_mutations"));
        let persona_tool = schemas
            .iter()
            .find(|s| s["function"]["name"] == "propose_persona_mutations")
            .unwrap();
        let desc = persona_tool["function"]["description"].as_str().unwrap();
        let mode_desc = persona_tool["function"]["parameters"]["properties"]["operations"]["items"]["properties"]["mode"]["description"]
            .as_str()
            .unwrap();
        assert!(desc.contains("聊天卡") && desc.contains("助手卡"));
        assert!(desc.contains("严禁在工具调用后退化成冷冰冰的通用 AI 客服腔"));
        assert!(mode_desc.contains("严禁因库中已有同角色 pure_roleplay 卡而将助手卡降级"));
    }

    #[test]
    fn pure_roleplay_allowlist_prunes_write_ui_and_online_tools() {
        // 默认 allow_library_read = false：仅保留记忆工具，剥离所有 read 查库工具
        assert!(is_tool_allowed_in_pure_roleplay("recall_memories", false));
        assert!(is_tool_allowed_in_pure_roleplay("update_user_memory", false));
        assert!(!is_tool_allowed_in_pure_roleplay("query_library", false));
        assert!(!is_tool_allowed_in_pure_roleplay("get_library_overview", false));
        assert!(!is_tool_allowed_in_pure_roleplay("list_taxonomy", false));
        assert!(!is_tool_allowed_in_pure_roleplay("read_library_page", false));
        assert!(!is_tool_allowed_in_pure_roleplay("get_work_detail", false));
        assert!(!is_tool_allowed_in_pure_roleplay("read_tool_artifact", false));
        assert!(!is_tool_allowed_in_pure_roleplay("propose_work_mutations", false));

        // 显式开启 allow_library_read = true：放行只读查库，仍拦截写库/UI/联网/批量整理
        assert!(is_tool_allowed_in_pure_roleplay("query_library", true));
        assert!(is_tool_allowed_in_pure_roleplay("list_taxonomy", true));
        assert!(is_tool_allowed_in_pure_roleplay("recall_memories", true));
        assert!(is_tool_allowed_in_pure_roleplay("update_user_memory", true));
        assert!(!is_tool_allowed_in_pure_roleplay("propose_work_mutations", true));
        assert!(!is_tool_allowed_in_pure_roleplay("navigate_ui", true));
        assert!(!is_tool_allowed_in_pure_roleplay("search_remote_catalog", true));
        assert!(!is_tool_allowed_in_pure_roleplay("propose_memory_optimization", true));
    }

    #[test]
    fn batch_search_artifact_tool_meta_maps_to_online_group() {
        let (label, group) = tool_meta("search_remote_catalog_batch");
        assert_eq!(label, "批量在线检索结果");
        assert_eq!(group, "online");
    }
}

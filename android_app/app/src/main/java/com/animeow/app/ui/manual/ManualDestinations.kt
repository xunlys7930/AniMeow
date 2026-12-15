package com.animeow.app.ui.manual

import com.animeow.app.ui.navigation.*
import com.animeow.app.ui.search.ToolNames

/** Only link to destinations that do not require a selected work or initiate a write. */
internal fun manualDestination(title: String): Pair<String, String>? = when (title) {
    "如何查某集哪天看过" -> "选择作品查打卡" to WORK_RECORDS_ROUTE
    "如何再次追完一部作品" -> "选作品查看重看轮次" to WORK_RECORDS_ROUTE
    "B 站追番清单" -> "选择追番清单" to FOLLOW_LIST_ROUTE
    ToolNames.ALL -> "打开全部工具" to PROFILE_TOOLS_ROUTE
    ToolNames.CATEGORIES -> "设置分类显示" to "$PROFILE_TOOLS_ROUTE?section=categories"
    "导出完整备份", "恢复原生备份", "导入原版数据" -> "查看数据与迁移" to "$PROFILE_TOOLS_ROUTE?section=data"
    "获取小说" -> "搜索小说" to NOVELIA_ROUTE
    ToolNames.LIVE -> "搜索真人影视" to LIVE_SEARCH_ROUTE
    "怎么找到设置" -> "搜索设置" to "$GLOBAL_SEARCH_ROUTE?scope=settings"
    "找回下载的小说" -> "查看小说下载" to NOVELIA_DOWNLOADS_ROUTE
    "调整底栏与屏幕底部的距离" -> "调整底部留白" to customizationRoute("底部留白", "nav")
    "液态玻璃与悬浮胶囊" -> "调整底栏背景" to customizationRoute("底栏背景不透明度", "nav")
    "去掉封面下方的白框" -> "调整卡片底色" to customizationRoute("卡片底色不透明度", "cover")
    "调整状态角标底色" -> "调整状态底色" to customizationRoute("状态底色不透明度", "cover")
    "调整评分角标底色" -> "调整评分底色" to customizationRoute("评分底色不透明度", "cover")
    "整体风格与动效" -> "选择动效强度" to customizationRoute("动效强度", "motion")
    "进入与返回动画" -> "选择页面过渡" to customizationRoute("页面过渡", "motion")
    "更换评分图标" -> "去改评分图标" to customizationRoute("评分图标", "card")
    "功能图标与交互动效" -> "去改功能图标" to customizationRoute(section = "icons")
    "品牌定制", "上传自定义桌面图标" -> "更换桌面图标" to BRANDING_ROUTE
    "观看进度的两种操作方式" -> "调整进度操作" to customizationRoute("详情进度操作", "behavior")
    "启用卡片滑动快捷操作" -> "设置卡片滑动" to customizationRoute("卡片滑动", "behavior")
    "预测性返回手势" -> "设置预测性返回" to customizationRoute("预测性返回", "behavior")
    "避免误触退出与恢复默认" -> "设置返回退出方式" to customizationRoute("返回退出方式", "behavior")
    "首页编排与各页密度", "详情布局与模块排序" -> "打开首页与详情" to customizationRoute(section = "layout")
    "预置与导入字体" -> "打开字体与阅读" to customizationRoute(section = "size")
    "外观与阅读", "整套外观预设" -> "打开外观与阅读" to CUSTOMIZATION_ROUTE
    "主题色与强调色分别设置", "每次启动随机强调色", "强调色渐变与流动", "黑夜模式" ->
        "打开主题与配色" to customizationRoute(section = "visual")
    "回收站" -> "查看回收站" to TRASH_ROUTE
    "查重与合并" -> "检查重复作品" to DUPLICATES_ROUTE
    "标签索引", "标签联合查找" -> "查看标签索引" to TAG_INDEX_ROUTE
    "系列书架" -> "打开系列书架" to SERIES_SHELF_ROUTE
    "追番提醒" -> "管理提醒" to REMINDER_MANAGEMENT_ROUTE
    "以图搜番" -> "打开以图搜番" to IMAGE_SEARCH_ROUTE
    "同步《开源阅读》书架与进度" -> "查看开源阅读同步" to LEGADO_SYNC_ROUTE
    "导入 Bangumi 收藏" -> "预览公开收藏" to BANGUMI_IMPORT_ROUTE
    "与 Bangumi 对比合并" -> "打开对比合并" to BANGUMI_UPLOAD_ROUTE
    "清单迁移、备份与同步怎么选" -> "从 Bangumi 补齐收藏" to BANGUMI_ADD_ROUTE
    "Excel / CSV 搬家" -> "打开表格搬家" to SPREADSHEET_TRANSFER_ROUTE
    "用本机登录", "云账号", "自动云同步", "Bangumi 登录与同步" -> "打开云账号与设备备份" to CLOUD_ACCOUNT_ROUTE
    "全局搜索", "全局搜索快捷动作" -> "打开全局搜索" to GLOBAL_SEARCH_ROUTE
    "在线搜索作品" -> "搜索在线作品" to "$GLOBAL_SEARCH_ROUTE?scope=online"
    "开发者消息与公告" -> "查看公告" to ANNOUNCEMENTS_ROUTE
    "诊断与操作轨迹" -> "查看诊断" to DIAGNOSTICS_ROUTE
    "缓存管理" -> "管理缓存" to CACHE_ROUTE
    "帮助与常见问题" -> "查看常见问题" to HELP_ROUTE
    "更新日志" -> "查看更新日志" to CHANGELOG_ROUTE
    "关于与维护", "更新与备用下载" -> "打开关于与维护" to ABOUT_ROUTE
    else -> null
}

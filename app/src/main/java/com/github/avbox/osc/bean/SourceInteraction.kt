package com.github.avbox.osc.bean

/** Some subscriptions expose account operations as sites and as ordinary video IDs. */
internal object SourceInteraction {
    private val configIds = setOf("wexconfig", "panconfig", "panconfigguard", "settings", "configcenter")
    private val panelIds = configIds + setOf(
        "mypan", "mypanguard", "mydrive", "mycloud", "mycloudpan",
    )
    private val configLabels = listOf("配置中心", "设置中心", "設置中心", "网盘配置", "网盘设置", "云盘配置", "云盘设置")
    private val panelLabels = configLabels + listOf(
        "网盘管理", "云盘管理", "账号管理", "账号设置", "帐号管理",
    )
    private val commandNames = setOf("登录", "注册", "退出登录", "扫码", "授权", "解绑", "清除缓存", "输入账号")
    private val commands = listOf(
        "扫码登录", "扫码授权", "登录授权", "扫码登陆", "掃碼登入", "退出登录", "注销登录",
        "清除cookie", "清空cookie", "删除cookie", "重置cookie", "输入cookie", "cookie手动输入",
        "手动输入", "网页登录", "网页配置中心", "网盘线路排序", "多线程代理模式",
    )
    private const val PROVIDER = "(?:夸克|百度|uc|光鸭|天翼|迅雷|阿里|115|123|移动|联通|电信|小米|腾讯微云)"
    private val driveName = Regex("(?:(?:个人|私人)?$PROVIDER?(?:网盘|云盘)|我的$PROVIDER)")
    private val accountAction = Regex(
        "(?:$PROVIDER(?:网盘|云盘)?|网盘|云盘)(?:注册|登录|授权|绑定|解绑|清除|退出|cookie)",
    )

    private fun normalize(value: String) = value.filter { it.isLetterOrDigit() }.lowercase()
        .replace('網', '网').replace('盤', '盘').replace('雲', '云')

    private val menuName = Regex("$PROVIDER(?:网盘|云盘)|综合设置|綜合設置|綜合設定")
    private val actionId = Regex("login|logout|register|cookie|auth|token|qrcode|scan|bind|clear|delete|reset|登录|注册|扫码|授权|清除|解绑|退出|输入")

    private fun labels(site: SourceBean): List<String> {
        val api = site.api.orEmpty()
        val csp = if (api.startsWith("csp_", ignoreCase = true)) api.substring(4) else ""
        return listOf(site.key.orEmpty(), site.name.orEmpty(), csp).map(::normalize)
    }

    fun isConfigurationCenter(site: SourceBean): Boolean =
        labels(site).any { label -> label in configIds || configLabels.any { it in label } }

    fun canListMenu(site: SourceBean?, sort: MovieSort.SortData): Boolean {
        if (site?.configurationCenter != true || !menuName.matches(normalize(sort.name.orEmpty()))) return false
        val id = normalize(sort.id.orEmpty())
        return id.isNotEmpty() && !isCommandLabel(id) && !actionId.containsMatchIn(id)
    }

    fun requiresSelection(site: SourceBean): Boolean =
        labels(site).any { label ->
            label in panelIds || driveName.matches(label) ||
                (label.startsWith("我的") && ("网盘" in label || "云盘" in label)) ||
                isCommandLabel(label)
        }

    fun isCommand(name: String?): Boolean = !name.isNullOrBlank() && isCommandLabel(normalize(name))

    private fun isCommandLabel(label: String): Boolean =
        label in commandNames || panelLabels.any { it in label } ||
            commands.any { it in label } || accountAction.containsMatchIn(label) ||
            ("cookie" in label && ("清除" in label || "清空" in label || "删除" in label || "重置" in label))
}

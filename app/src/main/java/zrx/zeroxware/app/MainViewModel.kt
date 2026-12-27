package zrx.zeroxware.app

import android.app.Application
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import zrx.zeroxware.BuildConfig
import zrx.zeroxware.core.HookStatus
import zrx.zeroxware.core.LsposedScopeSync
import zrx.zeroxware.core.RootResult
import zrx.zeroxware.core.ScopeTargets
import zrx.zeroxware.icons.IconConverter
import zrx.zeroxware.icons.IconLook
import zrx.zeroxware.system.PopOutKeyDaemon
import zrx.zeroxware.system.PredictiveBack
import zrx.zeroxware.system.RebootNotice
import zrx.zeroxware.system.ServerModule
import zrx.zeroxware.system.ServerSettings
import zrx.zeroxware.systemapps.AboutBannerPicture
import zrx.zeroxware.systemapps.AboutSpecs

/**
 * Holds [UiState] and runs what the screen asks for. Settings.Global writes and everything else
 * that needs root go through [RootActions] off the main thread; the app's own preferences
 * (look, icon options) live in SharedPreferences.
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app get() = getApplication<Application>()
    private val converter = IconConverter(application)
    private val root = RootActions(application)
    private val prefs: SharedPreferences = application.getSharedPreferences(PREFS, 0)
    /** What the app knows of this phone; kept apart from [prefs], which backups carry to another one. */
    private val memory: SharedPreferences = application.getSharedPreferences("state", 0)
    /** Writes still waiting, by key: a newer value for the same key cancels the older one. */
    private val writes = HashMap<String, Job>()
    /** Processes a setting has been written for since their restart began. */
    private val late = HashSet<Restart>()
    private var packOptionsWrite: Job? = null
    private var vectorHadTime = false
    /** The look the icon page shows; null shows the one in use. */
    private var chosenLook: String? = null

    private val ui = MutableStateFlow(initialState())
    val state: StateFlow<UiState> = ui.asStateFlow()

    init {
        viewModelScope.launch {
            LsposedScopeSync.state.collect { scope ->
                val active = if (scope.connected || vectorHadTime) scope.connected else null
                ui.update { it.copy(moduleActive = active, scope = scope) }
            }
        }
        viewModelScope.launch {
            delay(VECTOR_ANSWERS_MS)
            vectorHadTime = true
            ui.update { it.copy(moduleActive = it.moduleActive ?: LsposedScopeSync.state.value.connected) }
        }
        refreshPredictiveBack()
        // Root is first asked for after the intro, where the user learns why.
        if (!ui.value.showIntro) checkRoot()
        reloadIconPacks()
    }

    private fun initialState() = UiState(
        showIntro = !prefs.getBoolean(PREF_INTRO_SEEN, false),
        appThemeMode = prefs.getInt(PREF_THEME, 0),
        monetColors = prefs.getBoolean(PREF_MONET, false),
        uiScale = prefs.getFloat(PREF_SCALE, 100f),
        values = readValues(),
        pendingRestart = rememberedRestarts(),
        icons = with(prefs) {
            IconPackState(
                autoRecolor = getBoolean(PREF_RECOLOR, true),
                replaceIconBackground = getBoolean(PREF_BACKGROUND, false),
                aospTint = getInt(PREF_TINT, IconPackState.DEFAULT_TINT).takeIf { getBoolean(PREF_TINTED, true) },
                aospInverted = getBoolean(PREF_INVERTED, false),
                aospScale = getFloat(PREF_AOSP_SCALE, 1f),
            )
        },
    )

    /** Restarts still due from before this start of the app; a reboot has done them all. */
    private fun rememberedRestarts(): Set<Restart> {
        if (memory.getInt(MEMORY_BOOT, -1) != bootCount()) return emptySet()
        val names = memory.getStringSet(MEMORY_RESTART, emptySet()).orEmpty()
        return Restart.entries.filter { it.name in names }.toSet()
    }

    private fun bootCount() = Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0)

    /** Restarts the changes wait for; a new one brings the bar back. */
    private fun setPending(pending: Set<Restart>) {
        val more = (pending - ui.value.pendingRestart).isNotEmpty()
        memory.edit {
            putInt(MEMORY_BOOT, bootCount())
            putStringSet(MEMORY_RESTART, pending.map { it.name }.toSet())
        }
        ui.update { it.copy(pendingRestart = pending, restartLater = it.restartLater && !more) }
    }

    /** The bar goes away until something else needs a restart. */
    fun restartLater() = ui.update { it.copy(restartLater = true) }

    private fun remember(key: String, value: Any) = prefs.edit {
        when (value) {
            is Boolean -> putBoolean(key, value)
            is Int -> putInt(key, value)
            is Float -> putFloat(key, value)
            else -> putString(key, value.toString())
        }
    }

    /** Runs [work] on the IO dispatcher and hands its result to [then] back on the main thread. */
    private fun <T> background(work: () -> T, then: (T) -> Unit) {
        viewModelScope.launch { then(withContext(Dispatchers.IO) { work() }) }
    }

    private fun report(result: RootResult, done: String? = null) =
        ui.update { it.copy(message = if (result.success) done else result.message, success = result.success) }

    private fun fail(message: String) = ui.update { it.copy(message = message, success = false) }

    private fun readValues(): Values {
        val resolver = app.contentResolver
        val stored = FeatureCatalog.keys.associateWith { Settings.Global.getString(resolver, it) }
        return stored + looks(stored)
    }

    fun refreshValues() = ui.update { it.copy(values = readValues()) }

    private fun showValue(key: String, value: String?) = ui.update { it.copy(values = it.values + (key to value)) }

    // Settings.Global

    /** Writes [option]; sliders send every frame, so their write waits until the value rests. */
    fun set(option: Option, value: String) {
        showValue(option.key, value)
        // A look that is not in use yet is set up without a restart: putting it on is one.
        val idle = option in FeatureCatalog.lookOptions && !IconLook.chosen(ui.value.values)
        queueWrite(option.key, if (option is SliderOption) SLIDER_SETTLE_MS else 0L, { root.put(option.key, value) }) {
            val restartToo = (option as? SwitchOption)?.restartToo ?: (option as? ChoiceOption)?.restartToo
            if (!idle) needRestart(setOfNotNull(option.restart, restartToo))
            if (option is SwitchOption && option.key in ScopeTargets.SERVER_KEYS && value == option.onValue) checkServerModule(option)
        }
    }

    /** system_server loads the module only when it starts: a feature hooked there says so when it cannot work yet. */
    private fun checkServerModule(option: Option) = background({ serverModule() }) { module ->
        if (module == null || module == ServerModule.CURRENT) return@background
        ui.update { it.copy(rebootNotice = RebootNotice(option.title, module)) }
    }

    /** By the mark system_server's module writes at boot; null when root cannot name system_server. */
    private fun serverModule(): ServerModule? {
        val pid = root.systemServerPid() ?: return null
        val mark = Settings.Global.getString(app.contentResolver, ServerSettings.MARK)?.split(' ')
        return when {
            mark?.getOrNull(0)?.toIntOrNull() != pid -> ServerModule.ABSENT
            mark.getOrNull(1) != BuildConfig.VERSION_CODE.toString() -> ServerModule.OLD
            else -> ServerModule.CURRENT
        }
    }

    fun dismissRebootNotice() = ui.update { it.copy(rebootNotice = null) }

    private fun needRestart(targets: Set<Restart>) {
        if (targets.isEmpty()) return
        ui.update { it.copy(restartLater = false) }
        late += targets
        setPending(ui.value.pendingRestart + targets)
    }

    /** Writes a list a block edits (exclusions, Bluetooth devices); it has no catalog option. */
    fun setRaw(key: String, value: String) {
        showValue(key, value)
        queueWrite(key, 0L, { root.putList(key, value) })
    }

    /** A newer write of [key] replaces this one; a failed write shows its error and the stored value again. */
    private fun queueWrite(key: String, wait: Long, write: () -> RootResult, written: () -> Unit = {}) {
        writes.remove(key)?.cancel()
        writes[key] = viewModelScope.launch {
            if (wait > 0) delay(wait)
            val result = withContext(Dispatchers.IO) { write() }
            if (result.success) return@launch written()
            fail(t("Не сохранилось: ", "Not saved: ") + result.message)
            showValue(key, readValues()[key])
        }
    }

    fun restart(target: Restart) = restart(listOf(target))

    /** Everything that waits, SystemUI last: its restart brings the lock screen up. */
    fun restartPending() = restart(ui.value.pendingRestart.sortedBy { it.ordinal })

    private fun restart(targets: List<Restart>) {
        if (targets.isEmpty() || ui.value.restarting != null) return
        viewModelScope.launch {
            for (target in targets) {
                late -= target
                ui.update { it.copy(restarting = target) }
                val result = withContext(Dispatchers.IO) { root.restart(target) }
                // What was written while the process went down may have missed it.
                if (result.success && target !in late) setPending(ui.value.pendingRestart - target)
                ui.update { it.copy(restarting = null) }
                report(result, t("${target.title} перезапущен", "${target.title} restarted"))
                if (!result.success) break
            }
        }
    }

    fun checkRoot() = background({ root.check().success }) { granted ->
        ui.update { it.copy(root = granted) }
        // After a reboot nothing else starts the key reader: vivo keeps SystemUI's request from
        // starting this app, so opening it brings the power-hold assistant back.
        if (granted) PopOutKeyDaemon.ensureRunning(app)
        if (granted) checkPictures()
    }

    /** No setting tells of AOSP icons: they are files in vivo's theme folder. */
    private fun checkPictures() = background({ root.hasPictures() }) { there ->
        val known = memory.getString(MEMORY_LOOK, null) == IconLook.AOSP
        if (there == null || there == known || ui.value.icons.applying) return@background
        memory.edit { if (there) putString(MEMORY_LOOK, IconLook.AOSP) else remove(MEMORY_LOOK) }
        refreshValues()
    }

    fun requestVectorScope() = LsposedScopeSync.grantMissing()

    fun dismissMessage() = ui.update { it.copy(message = null, success = null) }

    fun loadHookStatus() {
        ui.update { it.copy(hookStatusLoading = true) }
        background({ root.hookLogs() }) { result ->
            // A partial listing still has sections worth showing.
            val listed = result.success || "@@ " in result.message
            val status = if (listed) HookStatus.parse(result.message) else HookStatus(emptyList(), result.message)
            ui.update { it.copy(hookStatus = status, hookStatusLoading = false) }
        }
    }

    // Backup

    fun exportSettings(uri: Uri) = background({
        runCatching {
            val listing = root.globalSettings()
            check(listing.success) { listing.message }
            val global = SettingsBackup.parseGlobal(listing.message)
            app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(SettingsBackup.export(global, prefs).toByteArray()) }
            global.size
        }
    }) { result ->
        result.onSuccess { count ->
            ui.update { it.copy(message = t("Сохранено настроек: $count", "Saved $count settings"), success = true) }
        }.onFailure { fail(it.message ?: "Export failed") }
    }

    fun importSettings(uri: Uri) = background({
        runCatching {
            val backup = SettingsBackup.parse(app.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() })
            val written = root.importGlobal(SettingsBackup.importCommand(backup.global))
            check(written.success) { written.message }
            backup.prefs?.let { SettingsBackup.restorePreferences(it, prefs) }
            backup.global.size
        }
    }) { result ->
        result.onSuccess { count ->
            AppLanguage.init(app)
            chosenLook = null
            // The app's own look is in the file too.
            val now = initialState()
            ui.update {
                it.copy(
                    values = now.values, language = now.language, appThemeMode = now.appThemeMode, monetColors = now.monetColors,
                    uiScale = now.uiScale, icons = now.icons, restartLater = false,
                    message = t("Загружено настроек: $count", "Loaded $count settings"), success = true
                )
            }
            reloadIconPacks()
            setPending(Restart.entries.toSet())
        }.onFailure { fail(it.message ?: "Import failed") }
    }

    // About phone

    /** Crops [uri] to the About phone banner and installs it; the preview reads the app's own copy. */
    fun setAboutBanner(uri: Uri) {
        ui.update { it.copy(message = t("Ставлю картинку в «О телефоне»…", "Setting the About phone picture…"), success = null) }
        background({
            runCatching { AboutBannerPicture.prepare(app, uri) }.fold(
                { file ->
                    root.installAboutBanner(file, System.currentTimeMillis() / 1000)
                        .also { AboutBannerPicture.commit(app, file, it.success) }
                },
                { RootResult(false, it.message ?: it.toString()) },
            )
        }) { result ->
            refreshValues()
            report(result, t("Картинка установлена: откройте «О телефоне»", "Picture set: open About phone"))
        }
    }

    /** About phone specs as they are being typed, by key. */
    val specsDraft = mutableStateMapOf<String, String>()

    /** Writes the About phone spec texts and restarts Settings; an empty text keeps vivo's. */
    fun setAboutSpecs(texts: Map<String, String>) = background({
        root.setAboutSpecs(texts.mapValues { AboutSpecs.encode(it.value.trim()) })
    }) { result ->
        refreshValues()
        // Root may answer fine and still leave the keys empty: that is not applied.
        val stored = texts.filterValues { it.isNotBlank() }.keys.all { !ui.value.values[it].isNullOrEmpty() }
        if (result.success && stored) specsDraft.clear()
        val message = when {
            !result.success -> result.message
            !stored -> t("Root ответил, но характеристики не записались", "Root answered but the specs were not written")
            else -> t("Характеристики применены: откройте «О телефоне»", "Specs applied: open About phone")
        }
        ui.update { it.copy(message = message, success = result.success && stored) }
    }

    fun resetAboutBanner() = background({ root.resetAboutBanner() }) { result ->
        if (result.success) AboutBannerPicture.local(app).delete()
        refreshValues()
        report(result, t("Вернул баннер OriginOS", "OriginOS banner restored"))
    }

    // Predictive back

    fun refreshPredictiveBack() = background({ PredictiveBack.read() }) { value ->
        if (value == null) return@background
        ui.update { it.copy(predictiveBack = value) }
        // Older builds did not store the choice: take it from the property once.
        if (Settings.Global.getString(app.contentResolver, "zeroxware_predictive_back") == null) {
            background({ PredictiveBack.remember(app, value) }) {}
        }
    }

    fun setPredictiveBack(enabled: Boolean) {
        ui.update { it.copy(predictiveBack = enabled) }
        background({
            val result = PredictiveBack.set(enabled)
            if (result.success) PredictiveBack.remember(app, enabled)
            result to PredictiveBack.read()
        }) { (result, actual) ->
            ui.update {
                it.copy(
                    predictiveBack = actual ?: !enabled,
                    message = if (result.success) null else t("Не сохранилось: ", "Not saved: ") + result.message,
                    success = if (result.success) null else false
                )
            }
        }
    }

    // The app's own look

    fun acceptIntro() {
        remember(PREF_INTRO_SEEN, true)
        ui.update { it.copy(showIntro = false) }
        checkRoot()
        LsposedScopeSync.requestAgain()
    }

    fun setAppThemeMode(value: Int) {
        val mode = value.coerceIn(0, 2)
        remember(PREF_THEME, mode)
        ui.update { it.copy(appThemeMode = mode) }
    }

    fun setMonetColors(enabled: Boolean) {
        remember(PREF_MONET, enabled)
        ui.update { it.copy(monetColors = enabled) }
    }

    fun setUiScale(value: Float) {
        val scale = value.coerceIn(UI_SCALES_TYPED.first.toFloat(), UI_SCALES_TYPED.last.toFloat())
        remember(PREF_SCALE, scale)
        ui.update { it.copy(uiScale = scale) }
    }

    fun setLanguage(language: String) {
        AppLanguage.set(app, language)
        ui.update { it.copy(language = language) }
    }

    // Icons

    private fun icons(change: (IconPackState) -> IconPackState) = ui.update { it.copy(icons = change(it.icons)) }

    private fun reloadIconPacks() = background({ converter.installedPacks() }) { packs ->
        icons { it.copy(packs = packs) }
        countPack()
    }

    /** Shows the settings of [look]; null goes back to the one in use. Nothing is applied yet. */
    fun showLook(look: String?) {
        chosenLook = look
        ui.update { it.copy(values = it.values + looks(it.values)) }
        countPack()
    }

    /** The looks as [IconLook] keeps them among the values. */
    private fun looks(values: Values): Values {
        val used = IconLook.read(values, memory.getString(MEMORY_LOOK, null) == IconLook.AOSP)
        return mapOf(IconLook.USED to used, IconLook.SHOWN to (chosenLook ?: used))
    }

    private fun countPack() {
        val look = IconLook.shown(ui.value.values)
        icons { it.copy(coverage = null) }
        val pack = ui.value.icons.packs.firstOrNull { IconLook.PACK + it.packageName == look } ?: return
        background({ runCatching { converter.coverage(pack) }.getOrNull() }) { coverage ->
            if (IconLook.shown(ui.value.values) == look) icons { it.copy(coverage = coverage) }
        }
    }

    /** Four icons in [look], drawn with what is set for it now. */
    fun iconSamples(look: String) = converter.samples(look, ui.value.values, ui.value.icons)

    /** Stores one of the icon options the app keeps itself, and shows it. */
    private fun iconOption(key: String, value: Any, change: (IconPackState) -> IconPackState, after: () -> Unit = {}) {
        remember(key, value)
        icons(change)
        after()
    }

    fun setAospInverted(enabled: Boolean) = iconOption(PREF_INVERTED, enabled, { it.copy(aospInverted = enabled) })
    fun setAospScale(scale: Float) = iconOption(PREF_AOSP_SCALE, scale, { it.copy(aospScale = scale) })
    fun setAutoRecolor(enabled: Boolean) = iconOption(PREF_RECOLOR, enabled, { it.copy(autoRecolor = enabled) }, ::pushPackOptions)
    fun setReplaceIconBackground(enabled: Boolean) =
        iconOption(PREF_BACKGROUND, enabled, { it.copy(replaceIconBackground = enabled) }, ::pushPackOptions)

    fun setAospTint(tint: Int?) {
        if (tint != null) remember(PREF_TINT, tint)
        iconOption(PREF_TINTED, tint != null, { it.copy(aospTint = tint) })
    }

    /** The themed glyph on the glass, or the app's own icon under it. */
    fun setGlassGlyph(themed: Boolean) {
        showValue(Keys.GLASS_KEEP_ICONS, if (themed) "0" else "1")
        val inUse = IconLook.used(ui.value.values) == IconLook.GLASS
        val turnOn = themed && inUse && !ui.value.values.on(Keys.THEMED_ICONS)
        if (turnOn) showValue(Keys.THEMED_ICONS, "1")
        val too = if (turnOn) root.themed(true) else ""
        queueWrite(Keys.GLASS_KEEP_ICONS, 0L, { root.put(Keys.GLASS_KEEP_ICONS, if (themed) "0" else "1", too) }) {
            if (inUse) needRestart(setOf(Restart.LAUNCHER))
            refreshValues()
        }
    }

    /** The live pack's options change at once when that pack is the one in use. */
    private fun pushPackOptions() {
        val icons = ui.value.icons
        if (!IconLook.chosen(ui.value.values) || !IconLook.used(ui.value.values).startsWith(IconLook.PACK)) return
        packOptionsWrite?.cancel()
        packOptionsWrite = viewModelScope.launch {
            delay(PACK_OPTIONS_SETTLE_MS)
            val result = withContext(Dispatchers.IO) { root.setLiveIconPackOptions(icons.autoRecolor, icons.replaceIconBackground) }
            if (!result.success) fail(result.message)
        }
    }

    /** Puts the shown look on the home screen in place of the one in use; the launcher restarts with it. */
    fun applyLook() {
        val look = IconLook.shown(ui.value.values)
        val asked = ui.value.icons
        if (asked.applying) return
        icons { it.copy(applying = true, progress = 0f) }
        background({
            when {
                look == IconLook.AOSP -> runCatching {
                    root.apply(converter.buildThemed(asked.aospTint, asked.aospInverted, asked.aospScale, ::showProgress), asked.aospTint)
                }.getOrElse { RootResult(false, t("Не удалось собрать значки", "Conversion failed")) }
                look.startsWith(IconLook.PACK) -> root.applyIconPack(look.removePrefix(IconLook.PACK), asked.autoRecolor, asked.replaceIconBackground)
                else -> root.useLook(look)
            }
        }) { result ->
            icons { it.copy(applying = false, progress = if (result.success) 1f else 0f) }
            report(result, t("Значки применены", "Icons applied"))
            if (result.success) {
                memory.edit { putString(MEMORY_LOOK, look) }
                refreshValues()
                setPending(ui.value.pendingRestart - Restart.LAUNCHER)
            }
        }
    }

    private fun showProgress(done: Int, total: Int) = icons { it.copy(progress = if (total > 0) done.toFloat() / total else 0f) }

    companion object {
        private const val SLIDER_SETTLE_MS = 250L
        /** How long Vector has to bind its service before the module counts as off. */
        private const val VECTOR_ANSWERS_MS = 2000L
        private const val MEMORY_RESTART = "pending_restart"
        private const val MEMORY_BOOT = "pending_restart_boot"
        private const val MEMORY_LOOK = "icons_applied"
        const val PREFS = "settings"
        private const val PACK_OPTIONS_SETTLE_MS = 150L
        private const val PREF_INTRO_SEEN = "intro_seen"
        const val PREF_THEME = "app_theme_mode"
        const val PREF_MONET = "monet_colors"
        private const val PREF_SCALE = "ui_scale"
        private const val PREF_RECOLOR = "auto_recolor"
        private const val PREF_BACKGROUND = "replace_icon_background"
        private const val PREF_TINTED = "aosp_filter"
        private const val PREF_TINT = "aosp_tint"
        private const val PREF_INVERTED = "aosp_inverted"
        private const val PREF_AOSP_SCALE = "aosp_scale"
    }
}

package se.majid.tvlauncher

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Simple two-row Android TV launcher.
 *  Row 1: user-picked apps (click = open, long-click = system "App info" page)
 *  Row 2: user-picked TV inputs such as HDMI 1 / HDMI 2 (click = switch, long-click = remove)
 *  Top bar: clock + button that opens Android Settings.
 * The last focused tile is remembered and focused again when the launcher comes back.
 */
class MainActivity : Activity() {

    private lateinit var store: Store
    private lateinit var rowApps: LinearLayout
    private lateinit var rowInputs: LinearLayout
    private lateinit var btnSettings: View

    /** While rows are rebuilt, focus jumps around; don't overwrite the remembered tile. */
    private var suppressSave = false

    private val tvInputManager: TvInputManager? by lazy {
        try {
            getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
        } catch (e: Exception) {
            null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = Store(this)

        rowApps = findViewById(R.id.row_apps)
        rowInputs = findViewById(R.id.row_inputs)
        btnSettings = findViewById(R.id.btn_settings)

        btnSettings.tag = KEY_SETTINGS
        btnSettings.setOnClickListener {
            store.lastSelection = KEY_SETTINGS
            safeStart(Intent(Settings.ACTION_SETTINGS))
        }
        btnSettings.setOnFocusChangeListener { v, hasFocus -> onTileFocus(v, hasFocus, KEY_SETTINGS) }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    @Deprecated("Launcher must not close on Back")
    override fun onBackPressed() {
        // Home screen: ignore Back.
    }

    // ---------------------------------------------------------------- rows

    private fun refresh() {
        val target = store.lastSelection
        suppressSave = true
        buildAppsRow()
        buildInputsRow()
        rowApps.post {
            focusKey(target)
            suppressSave = false
        }
    }

    private fun buildAppsRow() {
        rowApps.removeAllViews()
        for (pkg in store.apps) {
            val label = appLabel(pkg) ?: continue // uninstalled -> skip
            val tile = makeTile(rowApps, "app:$pkg", label, appIcon(pkg), appBanner(pkg))
            tile.setOnClickListener {
                store.lastSelection = "app:$pkg"
                launchApp(pkg)
            }
            tile.setOnLongClickListener {
                store.lastSelection = "app:$pkg"
                openAppInfo(pkg)
                true
            }
        }
        val add = makeTile(rowApps, KEY_ADD_APP, getString(R.string.add_app), getDrawable(R.drawable.ic_add), null)
        add.setOnClickListener { pickApps() }
    }

    private fun buildInputsRow() {
        rowInputs.removeAllViews()
        val available = availableInputs().associateBy { it.id }
        for (id in store.inputs) {
            val info = available[id] ?: continue
            val label = inputLabel(info)
            val icon: Drawable? = (try { info.loadIcon(this) } catch (e: Exception) { null }) ?: getDrawable(R.drawable.ic_input)
            val tile = makeTile(rowInputs, "input:$id", label, icon, null)
            tile.setOnClickListener {
                store.lastSelection = "input:$id"
                launchInput(info)
            }
            tile.setOnLongClickListener {
                confirmRemoveInput(id, label)
                true
            }
        }
        val add = makeTile(rowInputs, KEY_ADD_INPUT, getString(R.string.add_input), getDrawable(R.drawable.ic_add), null)
        add.setOnClickListener { pickInputs() }
    }

    private fun makeTile(parent: LinearLayout, key: String, label: String, icon: Drawable?, banner: Drawable?): View {
        val tile = LayoutInflater.from(this).inflate(R.layout.item_tile, parent, false)
        val bannerView = tile.findViewById<ImageView>(R.id.banner)
        val content = tile.findViewById<View>(R.id.content)
        if (banner != null) {
            bannerView.setImageDrawable(banner)
            bannerView.visibility = View.VISIBLE
            content.visibility = View.GONE
        } else {
            tile.findViewById<ImageView>(R.id.icon).setImageDrawable(icon)
            tile.findViewById<TextView>(R.id.label).text = label
        }
        tile.tag = key
        tile.contentDescription = label
        tile.setOnFocusChangeListener { v, hasFocus -> onTileFocus(v, hasFocus, key) }
        parent.addView(tile)
        return tile
    }

    private fun onTileFocus(v: View, hasFocus: Boolean, key: String) {
        val scale = if (hasFocus) 1.1f else 1f
        v.animate().scaleX(scale).scaleY(scale).translationZ(if (hasFocus) 8f else 0f).setDuration(150).start()
        if (hasFocus && !suppressSave) store.lastSelection = key
    }

    private fun focusKey(key: String?) {
        val target: View? = key?.let { window.decorView.findViewWithTag<View>(it) }
        (target ?: rowApps.getChildAt(0))?.requestFocus()
    }

    // ---------------------------------------------------------------- apps

    private data class AppEntry(val pkg: String, val label: String)

    @Suppress("DEPRECATION")
    private fun launchableApps(): List<AppEntry> {
        val pm = packageManager
        val map = LinkedHashMap<String, AppEntry>()
        for (category in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            val query = Intent(Intent.ACTION_MAIN).addCategory(category)
            for (ri in pm.queryIntentActivities(query, 0)) {
                val pkg = ri.activityInfo.packageName
                if (pkg == packageName || map.containsKey(pkg)) continue
                map[pkg] = AppEntry(pkg, ri.loadLabel(pm).toString())
            }
        }
        return map.values.sortedBy { it.label.lowercase() }
    }

    private fun pickApps() {
        val apps = launchableApps()
        showPicker(
            getString(R.string.pick_apps),
            apps.map { it.pkg },
            apps.map { it.label as CharSequence }.toTypedArray(),
            store.apps
        ) { result ->
            store.apps = result
            store.lastSelection = KEY_ADD_APP
            refresh()
        }
    }

    @Suppress("DEPRECATION")
    private fun appLabel(pkg: String): String? = try {
        val info = packageManager.getApplicationInfo(pkg, 0)
        packageManager.getApplicationLabel(info).toString()
    } catch (e: Exception) {
        null
    }

    private fun appIcon(pkg: String): Drawable? = try {
        packageManager.getApplicationIcon(pkg)
    } catch (e: Exception) {
        null
    }

    /** TV apps usually ship a 320x180 banner; prefer it over the square icon. */
    private fun appBanner(pkg: String): Drawable? = try {
        val pm = packageManager
        pm.getLeanbackLaunchIntentForPackage(pkg)?.let { pm.getActivityBanner(it) }
            ?: pm.getApplicationBanner(pkg)
    } catch (e: Exception) {
        null
    }

    private fun launchApp(pkg: String) {
        val pm = packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            toast(R.string.cannot_open)
            return
        }
        safeStart(intent)
    }

    /** System "App info" screen: Force stop, Clear data, Uninstall, Permissions ... */
    private fun openAppInfo(pkg: String) {
        safeStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null)))
    }

    // ---------------------------------------------------------------- inputs

    private fun availableInputs(): List<TvInputInfo> = try {
        tvInputManager?.tvInputList.orEmpty()
            .filter { !it.isHidden(this) }
            .sortedWith(compareBy<TvInputInfo>({ !it.isPassthroughInput }, { inputLabel(it) }))
    } catch (e: Exception) {
        emptyList()
    }

    private fun inputLabel(info: TvInputInfo): String {
        val custom = try { info.loadCustomLabel(this)?.toString() } catch (e: Exception) { null }
        return if (!custom.isNullOrBlank()) custom else info.loadLabel(this).toString()
    }

    private fun inputTypeName(type: Int): String = when (type) {
        TvInputInfo.TYPE_HDMI -> "HDMI"
        TvInputInfo.TYPE_TUNER -> "TV"
        TvInputInfo.TYPE_COMPONENT -> "Component"
        TvInputInfo.TYPE_COMPOSITE -> "AV"
        TvInputInfo.TYPE_SCART -> "SCART"
        TvInputInfo.TYPE_VGA -> "VGA"
        TvInputInfo.TYPE_DVI -> "DVI"
        TvInputInfo.TYPE_SVIDEO -> "S-Video"
        TvInputInfo.TYPE_DISPLAY_PORT -> "DisplayPort"
        else -> ""
    }

    private fun pickInputs() {
        val inputs = availableInputs()
        if (inputs.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle(R.string.pick_inputs)
                .setMessage(R.string.no_inputs)
                .setPositiveButton(R.string.ok, null)
                .show()
            return
        }
        val labels = inputs.map { info ->
            val type = inputTypeName(info.type)
            val label = inputLabel(info)
            (if (type.isNotEmpty() && !label.contains(type, ignoreCase = true)) "$label  ($type)" else label) as CharSequence
        }.toTypedArray()
        showPicker(getString(R.string.pick_inputs), inputs.map { it.id }, labels, store.inputs) { result ->
            store.inputs = result
            store.lastSelection = KEY_ADD_INPUT
            refresh()
        }
    }

    private fun launchInput(info: TvInputInfo) {
        val uri = if (info.isPassthroughInput) {
            TvContract.buildChannelUriForPassthroughInput(info.id)
        } else {
            TvContract.buildChannelsUriForInput(info.id)
        }
        safeStart(Intent(Intent.ACTION_VIEW, uri), R.string.input_failed)
    }

    private fun confirmRemoveInput(id: String, label: String) {
        AlertDialog.Builder(this)
            .setTitle(label)
            .setMessage(R.string.remove_input_q)
            .setPositiveButton(R.string.remove) { _, _ ->
                store.inputs = store.inputs.filter { it != id }
                store.lastSelection = KEY_ADD_INPUT
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---------------------------------------------------------------- helpers

    /**
     * Multi-choice list. Items already on the row stay in their order,
     * newly checked items are appended at the end.
     */
    private fun showPicker(
        title: String,
        keys: List<String>,
        labels: Array<CharSequence>,
        current: List<String>,
        onDone: (List<String>) -> Unit
    ) {
        val checked = BooleanArray(keys.size) { keys[it] in current }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton(R.string.ok) { _, _ ->
                val selected = keys.filterIndexed { i, _ -> checked[i] }.toSet()
                val kept = current.filter { it in selected }
                val added = keys.filter { it in selected && it !in current }
                onDone(kept + added)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun safeStart(intent: Intent, errorRes: Int = R.string.cannot_open) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            toast(errorRes)
        }
    }

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_SHORT).show()

    companion object {
        private const val KEY_SETTINGS = "settings"
        private const val KEY_ADD_APP = "add:apps"
        private const val KEY_ADD_INPUT = "add:inputs"
    }
}

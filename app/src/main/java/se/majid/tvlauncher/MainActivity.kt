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
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

/**
 * Simple three-row Android TV launcher.
 *  Row 1: user-picked apps (click = open, long-click = system "App info" page)
 *  Row 2: user-picked IPTV channels (click = play, long-click = move/remove/edit)
 *  Row 3: user-picked TV inputs such as HDMI 1 / HDMI 2 (click = switch, long-click = remove)
 *  Top bar: clock + button that opens Android Settings.
 * The last focused tile is remembered and focused again when the launcher comes back.
 */
class MainActivity : Activity() {

    private lateinit var store: Store
    private lateinit var rowApps: LinearLayout
    private lateinit var rowIptv: LinearLayout
    private lateinit var rowInputs: LinearLayout
    private lateinit var btnSettings: View

    /** While rows are rebuilt, focus jumps around; don't overwrite the remembered tile. */
    private var suppressSave = false

    /**
     * Tile sizes in dp, computed from the actual screen height so all three
     * rows always fit on one screen (TV ~540dp tall, phone ~360dp).
     * The inputs row is half the height of the other two.
     */
    private var tileWidthDp = 200
    private var tileHeightDp = 102
    private var inputTileHeightDp = 51

    /** URL of the channel currently being moved with left/right, or null. */
    private var movingChannelUrl: String? = null

    /** The OK press that starts/ends move mode must not also click the tile. */
    private var moveClickGuardUntil = 0L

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

        computeTileSizes()
        rowApps = findViewById(R.id.row_apps)
        rowIptv = findViewById(R.id.row_iptv)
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
        // Home screen: ignore Back (move mode handles it in dispatchKeyEvent).
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val moving = movingChannelUrl
        if (moving != null && event.action == KeyEvent.ACTION_DOWN) {
            // Rows always run left-to-right (row name sits on the left).
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    moveChannel(moving, -1); return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    moveChannel(moving, +1); return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                    endMoveChannel(); return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    endMoveChannel()
                    return super.dispatchKeyEvent(event)
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // ---------------------------------------------------------------- rows

    private fun computeTileSizes() {
        val metrics = resources.displayMetrics
        val heightDp = metrics.heightPixels / metrics.density
        // Vertical budget outside the tiles: root padding 28 + top bar 48 +
        // row gaps 26 + scroll-view vertical padding 16 per row (48).
        val available = heightDp - 150f
        // Apps and IPTV tiles share 2/5 each, inputs 1/5; cap for big TVs,
        // the spacers in the layout centre the rows in the leftover space.
        tileHeightDp = (available * 2f / 5f).toInt().coerceIn(64, 110)
        inputTileHeightDp = tileHeightDp / 2
        tileWidthDp = (tileHeightDp * 1.9f).toInt().coerceIn(140, 210)
    }

    private fun refresh() {
        val target = store.lastSelection
        suppressSave = true
        buildAppsRow()
        buildIptvRow()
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

    private fun buildIptvRow() {
        rowIptv.removeAllViews()
        for ((index, channel) in store.channels.withIndex()) {
            val key = "iptv:${channel.url}"
            val tile = makeTile(
                rowIptv, key, channel.name,
                getDrawable(R.drawable.ic_tv), null, logoUrl = channel.logo
            )
            if (channel.url == movingChannelUrl) {
                tile.background = getDrawable(R.drawable.bg_tile_moving)
            }
            tile.setOnClickListener {
                if (System.currentTimeMillis() < moveClickGuardUntil) {
                    // OK press that started/ended move mode; not a play click.
                } else if (movingChannelUrl != null) {
                    endMoveChannel()
                } else {
                    store.lastSelection = key
                    playChannel(index)
                }
            }
            tile.setOnLongClickListener {
                store.lastSelection = key
                if (movingChannelUrl == null) channelMenu(channel)
                true
            }
        }
        val add = makeTile(rowIptv, KEY_ADD_IPTV, getString(R.string.add_channel), getDrawable(R.drawable.ic_add), null)
        add.setOnClickListener { addChannelMenu() }
    }

    private fun buildInputsRow() {
        rowInputs.removeAllViews()
        val available = availableInputs().associateBy { it.id }
        for (id in store.inputs) {
            val info = available[id] ?: continue
            val label = inputLabel(info)
            val icon: Drawable? = (try { info.loadIcon(this) } catch (e: Exception) { null }) ?: getDrawable(R.drawable.ic_input)
            val tile = makeTile(rowInputs, "input:$id", label, icon, null, compact = true)
            tile.setOnClickListener {
                store.lastSelection = "input:$id"
                launchInput(info)
            }
            tile.setOnLongClickListener {
                confirmRemoveInput(id, label)
                true
            }
        }
        val add = makeTile(rowInputs, KEY_ADD_INPUT, getString(R.string.add_input), getDrawable(R.drawable.ic_add), null, compact = true)
        add.setOnClickListener { pickInputs() }
    }

    private fun makeTile(
        parent: LinearLayout,
        key: String,
        label: String,
        icon: Drawable?,
        banner: Drawable?,
        logoUrl: String = "",
        compact: Boolean = false
    ): View {
        val tile = LayoutInflater.from(this).inflate(R.layout.item_tile, parent, false)
        tile.layoutParams = LinearLayout.LayoutParams(
            dp(tileWidthDp),
            dp(if (compact) inputTileHeightDp else tileHeightDp)
        ).apply { marginEnd = dp(16) }
        val bannerView = tile.findViewById<ImageView>(R.id.banner)
        val content = tile.findViewById<View>(R.id.content)
        if (banner != null) {
            bannerView.setImageDrawable(banner)
            bannerView.visibility = View.VISIBLE
            content.visibility = View.GONE
        } else {
            val iconView = tile.findViewById<ImageView>(R.id.icon)
            iconView.setImageDrawable(icon)
            val labelView = tile.findViewById<TextView>(R.id.label)
            labelView.text = label
            if (tileHeightDp < 90 && !compact) {
                // Short screen (phone): smaller icon, one name line.
                iconView.layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                labelView.maxLines = 1
            }
            if (logoUrl.isNotBlank()) {
                // Channel logos are wide; give them a wider box and one name line.
                iconView.layoutParams = LinearLayout.LayoutParams(
                    dp(minOf(110, tileWidthDp - 24)),
                    dp((tileHeightDp - 36).coerceIn(26, 44))
                )
                labelView.maxLines = 1
                LogoLoader.load(logoUrl, iconView, key)
            }
            if (compact) {
                // Inputs row is half the height of the other rows, icon beside the name,
                // so all three rows fit on one screen.
                val contentLayout = content as LinearLayout
                contentLayout.orientation = LinearLayout.HORIZONTAL
                iconView.layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
                labelView.maxLines = 1
                labelView.gravity = android.view.Gravity.CENTER_VERTICAL
                labelView.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(10) }
            }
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

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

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

    // ---------------------------------------------------------------- IPTV

    private fun playChannel(index: Int) {
        safeStart(
            Intent(this, PlayerActivity::class.java)
                .putExtra(PlayerActivity.EXTRA_INDEX, index)
        )
    }

    private fun addChannelMenu() {
        val items = arrayOf(
            getString(R.string.add_from_iran),
            getString(R.string.add_from_svt),
            getString(R.string.add_from_sweden),
            getString(R.string.add_from_playlist),
            getString(R.string.add_manual_channel)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.add_channel)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> loadPlaylist(IRAN_PLAYLIST_URL, getString(R.string.iran_channels))
                    1 -> pickChannels(getString(R.string.svt_channels), SVT_CHANNELS)
                    2 -> loadPlaylist(SWEDEN_PLAYLIST_URL, getString(R.string.sweden_channels))
                    3 -> askPlaylistUrl()
                    else -> editChannelDialog(null)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun askPlaylistUrl() {
        val input = EditText(this).apply {
            hint = "https://…/playlist.m3u"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setText(store.lastPlaylistUrl ?: "https://")
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.add_from_playlist)
            .setView(padded(input))
            .setPositiveButton(R.string.ok) { _, _ ->
                val url = input.text.toString().trim()
                if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
                    toast(R.string.invalid_url)
                    return@setPositiveButton
                }
                store.lastPlaylistUrl = url
                loadPlaylist(url, getString(R.string.playlist_channels))
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Downloads a playlist in the background, then opens the channel picker. */
    private fun loadPlaylist(url: String, title: String) {
        var cancelled = false
        val progress = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(R.string.loading_channels)
            .setNegativeButton(R.string.cancel) { _, _ -> cancelled = true }
            .setOnCancelListener { cancelled = true }
            .show()
        Thread {
            val result = try {
                Result.success(M3u.fetch(url))
            } catch (e: Exception) {
                Result.failure(e)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                progress.dismiss()
                if (cancelled) return@runOnUiThread
                result.onSuccess { channels ->
                    if (channels.isEmpty()) {
                        toast(R.string.no_channels)
                    } else {
                        pickChannels(title, channels)
                    }
                }.onFailure {
                    AlertDialog.Builder(this)
                        .setTitle(title)
                        .setMessage(getString(R.string.playlist_failed, it.message ?: ""))
                        .setPositiveButton(R.string.ok, null)
                        .show()
                }
            }
        }.start()
    }

    /**
     * Searchable multi-choice channel list. Channels already on the row are
     * checked; unchecking removes them. Channels that are not in this
     * playlist (added manually or from another list) are left untouched.
     */
    private fun pickChannels(title: String, source: List<Channel>) {
        val sourceUrls = source.mapTo(HashSet()) { it.url }
        val checked = store.channels.mapTo(HashSet()) { it.url }.apply { retainAll(sourceUrls) }

        val search = EditText(this).apply {
            hint = getString(R.string.search_channels)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
        }
        val list = ListView(this).apply {
            choiceMode = ListView.CHOICE_MODE_MULTIPLE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(380)
            )
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), 0)
            addView(search)
            addView(list)
        }

        var visible: List<Channel> = source
        fun labelOf(channel: Channel): String =
            if (channel.group.isNotBlank() && !channel.group.equals("Undefined", true)) {
                "${channel.name}  ·  ${channel.group}"
            } else {
                channel.name
            }

        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(container)
            .setPositiveButton(R.string.ok) { _, _ ->
                val kept = store.channels.filter { it.url !in sourceUrls || it.url in checked }
                val keptUrls = kept.mapTo(HashSet()) { it.url }
                val added = source.filter { it.url in checked && it.url !in keptUrls }
                store.channels = kept + added
                store.lastSelection = KEY_ADD_IPTV
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .create()

        fun updateTitle() {
            dialog.setTitle("$title  (${checked.size})")
        }
        fun showVisible() {
            list.adapter = ArrayAdapter(
                this,
                android.R.layout.simple_list_item_multiple_choice,
                visible.map { labelOf(it) }
            )
            visible.forEachIndexed { i, channel ->
                list.setItemChecked(i, channel.url in checked)
            }
            updateTitle()
        }
        list.setOnItemClickListener { _, _, position, _ ->
            val channel = visible[position]
            if (list.isItemChecked(position)) checked.add(channel.url) else checked.remove(channel.url)
            updateTitle()
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val query = s?.toString()?.trim()?.lowercase().orEmpty()
                visible = if (query.isEmpty()) {
                    source
                } else {
                    source.filter {
                        it.name.lowercase().contains(query) || it.group.lowercase().contains(query)
                    }
                }
                showVisible()
            }
        })

        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.72).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        showVisible()
        list.requestFocus()
    }

    /** Add a single channel by hand, or edit an existing one (null = add). */
    private fun editChannelDialog(existing: Channel?) {
        val nameInput = EditText(this).apply {
            hint = getString(R.string.channel_name)
            setSingleLine(true)
            setText(existing?.name ?: "")
        }
        val urlInput = EditText(this).apply {
            hint = getString(R.string.channel_url)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setText(existing?.url ?: "")
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), 0)
            addView(nameInput)
            addView(urlInput)
        }
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) R.string.add_manual_channel else R.string.edit_channel)
            .setView(container)
            .setPositiveButton(R.string.ok) { _, _ ->
                val url = urlInput.text.toString().trim()
                if (!url.startsWith("http://", true) && !url.startsWith("https://", true) &&
                    !url.startsWith("rtsp://", true)
                ) {
                    toast(R.string.invalid_url)
                    return@setPositiveButton
                }
                val name = nameInput.text.toString().trim().ifBlank { url }
                val channels = store.channels.toMutableList()
                if (existing == null) {
                    if (channels.any { it.url == url }) {
                        toast(R.string.channel_exists)
                        return@setPositiveButton
                    }
                    channels.add(Channel(name = name, url = url))
                } else {
                    val idx = channels.indexOfFirst { it.url == existing.url }
                    if (idx < 0) return@setPositiveButton
                    if (url != existing.url && channels.any { it.url == url }) {
                        toast(R.string.channel_exists)
                        return@setPositiveButton
                    }
                    channels[idx] = existing.copy(name = name, url = url)
                }
                store.channels = channels
                store.lastSelection = "iptv:$url"
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun channelMenu(channel: Channel) {
        val items = arrayOf(
            getString(R.string.move_channel),
            getString(R.string.edit_channel),
            getString(R.string.remove)
        )
        AlertDialog.Builder(this)
            .setTitle(channel.name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> startMoveChannel(channel)
                    1 -> editChannelDialog(channel)
                    else -> confirmRemoveChannel(channel)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmRemoveChannel(channel: Channel) {
        AlertDialog.Builder(this)
            .setTitle(channel.name)
            .setMessage(R.string.remove_channel_q)
            .setPositiveButton(R.string.remove) { _, _ ->
                store.channels = store.channels.filter { it.url != channel.url }
                store.lastSelection = KEY_ADD_IPTV
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun startMoveChannel(channel: Channel) {
        movingChannelUrl = channel.url
        moveClickGuardUntil = System.currentTimeMillis() + 700
        store.lastSelection = "iptv:${channel.url}"
        toast(R.string.move_hint)
        rebuildIptvRowKeepingFocus(channel.url)
    }

    private fun moveChannel(url: String, delta: Int) {
        val channels = store.channels.toMutableList()
        val from = channels.indexOfFirst { it.url == url }
        val to = from + delta
        if (from < 0 || to !in channels.indices) return
        val item = channels.removeAt(from)
        channels.add(to, item)
        store.channels = channels
        rebuildIptvRowKeepingFocus(url)
    }

    private fun endMoveChannel() {
        val url = movingChannelUrl ?: return
        movingChannelUrl = null
        moveClickGuardUntil = System.currentTimeMillis() + 700
        store.lastSelection = "iptv:$url"
        rebuildIptvRowKeepingFocus(url)
    }

    private fun rebuildIptvRowKeepingFocus(url: String) {
        suppressSave = true
        buildIptvRow()
        rowIptv.post {
            focusKey("iptv:$url")
            suppressSave = false
        }
    }

    private fun padded(view: View): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(12), dp(24), 0)
        addView(view)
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
        private const val KEY_ADD_IPTV = "add:iptv"
        private const val KEY_ADD_INPUT = "add:inputs"
        private const val IRAN_PLAYLIST_URL = "https://iptv-org.github.io/iptv/countries/ir.m3u"
        private const val SWEDEN_PLAYLIST_URL = "https://iptv-org.github.io/iptv/countries/se.m3u"

        /**
         * SVT's own live streams. The iptv-org Sweden list carries dead
         * copies of these (401/geo-blocked mirrors), so the official
         * akamaized addresses are built in. They only play from Sweden.
         * SVT Barn and SVT24 share one stream (Barn by day, 24 by night).
         */
        private val SVT_CHANNELS = listOf(
            Channel(
                "SVT1",
                "https://svt-live-channel.akamaized.net/l3/se/svt1/master-fmp4.m3u8?format=hls&defaultSubLang=1",
                logo = "https://i.imgur.com/j6KusQX.png", group = "SVT"
            ),
            Channel(
                "SVT2",
                "https://svt-live-channel.akamaized.net/l5/se/svt2/master-fmp4.m3u8?format=hls&defaultSubLang=1",
                logo = "https://i.imgur.com/pGWvCxp.png", group = "SVT"
            ),
            Channel(
                "SVT Barn / SVT24",
                "https://svt-live-channel.akamaized.net/l5/se/svtb/master-fmp4.m3u8?format=hls&defaultSubLang=1",
                logo = "https://i.imgur.com/uMEwuTH.png", group = "SVT"
            ),
            Channel(
                "Kunskapskanalen",
                "https://svt-live-channel.akamaized.net/l5/se/svtk/master-fmp4.m3u8?format=hls&defaultSubLang=1",
                logo = "https://upload.wikimedia.org/wikipedia/commons/thumb/3/37/Kunskapskanalen_2017.svg/960px-Kunskapskanalen_2017.svg.png",
                group = "SVT"
            )
        )
    }
}

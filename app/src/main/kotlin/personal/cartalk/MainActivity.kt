package personal.cartalk

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import personal.cartalk.core.Talk.Phase

/** What the app is doing and a button to start, then everything that can be set. */
class MainActivity : Activity() {
    private val scope = MainScope()
    private var refreshing: Job? = null
    private val talk by lazy { app.talk }

    private lateinit var page: LinearLayout
    private lateinit var wave: PixelWave
    private lateinit var headline: TextView
    private lateinit var explanation: TextView
    private lateinit var mainButton: Button
    private lateinit var setup: LinearLayout
    private lateinit var setupNote: TextView

    /** Every row knows how to show what is true now. */
    private val refreshers = mutableListOf<() -> Unit>()

    private val ready get() = app.phone.claudeInstalled && app.phone.helperOn

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(28))
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(page)
            setOnApplyWindowInsetsListener { view, insets ->
                @Suppress("DEPRECATION") // the replacement needs Android 11
                view.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
                insets
            }
        }
        setContentView(scroll)
        setup = setup()
        page.addView(hero())
        page.addView(speech())
        page.addView(unlocking())
        page.addView(driving())
        page.addView(setup)
    }

    // ---- the parts of the page ----

    private fun hero() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val round = dp(32).toFloat()
        background = box(getColor(R.color.hero), 0f, 0f, 0f, 0f, round, round, round, round)
        setPadding(dp(24), dp(20), dp(24), dp(24))
        addView(text(getString(R.string.app_name), 17, R.color.on_hero, bold = true))
        wave = PixelWave(context)
        addView(wave, below(22))
        headline = text("", 32, R.color.on_hero, bold = true)
        // Tells a screen reader when Claude starts or stops, which can take a few seconds.
        headline.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        addView(headline, below(22))
        explanation = text("", 16, R.color.on_hero).apply { setLineSpacing(0f, 1.15f) }
        addView(explanation, below(4))
        mainButton = Button(context).apply {
            isAllCaps = false
            textSize = 18f
            typeface = headline.typeface
            setTextColor(getColor(R.color.on_action))
            gravity = Gravity.CENTER
            minHeight = dp(60)
            stateListAnimator = null
            val shape = box(getColor(R.color.action), dp(18).toFloat())
            background = RippleDrawable(ColorStateList.valueOf(getColor(R.color.pixel_off)), shape, null)
            setOnClickListener { mainAction() }
        }
        addView(mainButton, below(22))
    }

    private fun speech() = section(
        "Spracherkennung",
        "Die Erkennung läuft nur auf diesem Handy, nichts wird gespeichert oder verschickt. Solange es zuhört, zeigt " +
            "Android den grünen Mikrofon-Punkt.",
    ) {
        val ears = app.ears
        toggle("Auf „Hey Claudia“ hören", { ears.on }, ::listen) {
            when (ears.status) {
                Ears.Status.OFF -> say("Startet Claude, ohne dass du tippst")
                Ears.Status.NOT_ALLOWED -> say("Das Mikrofon ist nicht erlaubt", trouble = true)
                Ears.Status.NO_HELPER -> say("Schalte erst den Helfer ein", trouble = true)
                Ears.Status.NO_CAR -> say("Wartet auf Android Auto")
                Ears.Status.BUSY -> say("Pause, solange du mit Claude sprichst oder telefonierst")
                Ears.Status.LISTENING -> say("Hört gerade zu")
                Ears.Status.SILENCED -> say("Android schaltet das Mikrofon gerade stumm", trouble = true)
                Ears.Status.RETRYING -> say("Das Mikrofon geht gerade nicht, neuer Versuch gleich", trouble = true)
                Ears.Status.BROKEN -> say("Funktioniert auf diesem Handy nicht", trouble = true)
            }
        }
        toggle("Auch ohne Android Auto", { ears.anywhere }, { ears.anywhere = it }) {
            when {
                !ears.on -> say("Gilt erst, wenn „Hey Claudia“ an ist")
                ears.anywhere -> say("Hört den ganzen Tag zu, das kostet Akku")
                else -> say("Hört nur zu, solange Android Auto läuft")
            }
        }
        toggle("Mit „Tschüss Claudia“ beenden", { app.options.endByVoice }, { app.options.endByVoice = it }) {
            say("Auch „Claudia, stopp“ oder „Gespräch beenden“")
        }
    }

    private fun unlocking() = section(
        "Automatisch entsperren",
        "Ist das Handy gesperrt, tippt die App im Auto deine PIN ein. Das löst jeder aus, der die Kachel drückt oder " +
            "„Hey Claudia“ sagt. Wer dein Handy und dein Auto hat, kommt damit ins Handy.\n\nDie PIN liegt verschlüsselt " +
            "auf diesem Handy. Schaltest du „PIN automatisch eingeben“ aus, wird sie gelöscht. Stimmt sie einmal nicht, " +
            "versucht die App es nicht wieder.",
    ) {
        val unlock = app.unlock
        toggle("PIN automatisch eingeben", { unlock.on }, ::typePin) {
            if (unlock.rejected) say("Die PIN wurde nicht angenommen", trouble = true)
            else say("Nur solange Android Auto läuft")
        }
        link("Dein Auto", { chooseCar() }) {
            when {
                unlock.anyCar -> say("Ohne Bluetooth, Android Auto genügt")
                !unlock.ready -> say("Noch nicht ausgewählt")
                !unlock.mayUseBluetooth -> say("${unlock.carName}: Bluetooth ist nicht erlaubt", trouble = true)
                unlock.carConnected -> say("${unlock.carName}, verbunden")
                else -> say("${unlock.carName}, gerade nicht verbunden")
            }
            end(if (unlock.ready) "Ändern" else "Wählen")
        }
        link("PIN", { if (unlock.ready) askForPin() else chooseCar() }) {
            say(if (unlock.rejected) "Bitte neu eingeben" else if (unlock.on) "Gespeichert" else "Keine gespeichert", unlock.rejected)
            end(if (unlock.on) "Ändern" else "Eingeben")
        }
        toggle("Danach wieder sperren", { app.options.lockAgain }, { app.options.lockAgain = it }) {
            say("Wenn das Handy vor dem Gespräch gesperrt war")
        }
    }

    private fun driving() = section("Im Auto") {
        row("Android Auto") {
            val connected = app.car.connected()
            say(if (connected) "Verbunden" else "Gerade nicht verbunden")
            end(if (connected) "✓" else "–", if (connected) R.color.accent else R.color.dim)
        }
        toggle("Unterbrechungen überbrücken", { app.options.autoResume }, { app.options.autoResume = it }) {
            say("Tippt für dich auf „Zum Fortsetzen tippen“, zum Beispiel nach einer Navi-Ansage")
        }
    }

    private fun setup() = section("Einrichtung", "Kein Internetzugriff, kein Konto.") {
        row("Claude-App") {
            val installed = app.phone.claudeInstalled
            say(if (installed) "Installiert" else "Fehlt noch, bitte installieren", trouble = !installed)
            end(if (installed) "✓" else "✗", if (installed) R.color.accent else R.color.warn)
        }
        link("Helfer", ::openHelperSettings) {
            val on = app.phone.helperOn
            say(if (on) "Eingeschaltet" else "Ausgeschaltet", trouble = !on)
            end(if (on) "✓" else "Einschalten")
        }
        link("App-Info", ::openAppInfo) {
            say(
                if (app.phone.helperOn) "Akku und Berechtigungen"
                else "Ist der Helfer ausgegraut: hier auf die drei Punkte, dann „Eingeschränkte Einstellungen zulassen“",
            )
            end("Öffnen")
        }
    }.also { setupNote = it.getChildAt(it.childCount - 1) as TextView }

    // ---- what a tap does ----

    private fun mainAction() {
        when {
            talk.busy -> talk.stop()
            !app.phone.claudeInstalled -> openStore()
            !app.phone.helperOn -> openHelperSettings()
            else -> talk.start(fresh = true)
        }
    }

    private fun listen(on: Boolean) {
        if (on && !app.ears.allowed) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MICROPHONE)
        else app.ears.on = on
    }

    private fun typePin(on: Boolean) {
        if (!on) app.unlock.forget() else if (app.unlock.ready) askForPin() else chooseCar()
    }

    private fun openHelperSettings() = startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

    private fun openStore() =
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + AndroidPhone.CLAUDE)))

    private fun openAppInfo() =
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    // ---- keeping it up to date ----

    override fun onResume() {
        super.onResume()
        app.ears.refresh() // without the helper nobody else has looked yet
        refreshing = scope.launch {
            launch { talk.state.collect { show() } }
            // The rest changes without telling us.
            while (true) {
                show()
                delay(2000)
            }
        }
    }

    override fun onPause() {
        refreshing?.cancel()
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun show() {
        showHero()
        // As long as something is missing, that comes first. Afterwards nobody needs it any more.
        val place = if (ready) page.childCount - 1 else 1
        if (page.indexOfChild(setup) != place) {
            page.removeView(setup)
            page.addView(setup, place)
        }
        setupNote.text = if (app.phone.helperOn) "Kein Internetzugriff, kein Konto." else HELPER_NOTE
        refreshers.forEach { it() }
    }

    private fun showHero() {
        val state = talk.state.value
        val listening = app.ears.status == Ears.Status.LISTENING
        fun say(title: String, more: String, mood: PixelWave.Mood) {
            if (headline.text.toString() != title) headline.text = title
            explanation.text = more
            wave.mood = mood
        }
        when {
            state.phase == Phase.STARTING -> say("Einen Moment", state.detail, PixelWave.Mood.STARTING)
            // The goodbye is read from Claude's screen, and this one is in front of it.
            state.phase == Phase.TALKING -> say("Gespräch läuft", "Zum Beenden auf den Knopf tippen.", PixelWave.Mood.TALKING)
            state.phase == Phase.STOPPING -> say("Bis gleich", "Claude wird beendet", PixelWave.Mood.QUIET)
            state.phase == Phase.PROBLEM -> say("Das ging nicht", state.detail, PixelWave.Mood.TROUBLE)
            !app.phone.claudeInstalled -> say("Fast fertig", "Es fehlt noch die Claude-App.", PixelWave.Mood.TROUBLE)
            !app.phone.helperOn -> say(
                "Fast fertig", "Schalte noch den Helfer ein. Ohne ihn kann die App Claude nicht bedienen.", PixelWave.Mood.TROUBLE,
            )
            listening -> say(
                "Ich höre zu", state.detail.ifEmpty { "Sag „Hey Claudia“ oder tippe auf den Knopf." }, PixelWave.Mood.LISTENING,
            )
            else -> say("Bereit", state.detail.ifEmpty { "Tippe auf den Knopf, dann öffnet sich Claude." }, PixelWave.Mood.QUIET)
        }
        mainButton.text = when {
            state.busy -> "Beenden"
            !app.phone.claudeInstalled -> "Claude-App installieren"
            !app.phone.helperOn -> "Helfer einschalten"
            else -> "Mit Claudia sprechen"
        }
    }

    // ---- putting a page together ----

    private fun section(title: String, note: String? = null, rows: Card.() -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(26), dp(16), 0)
        addView(
            text(title, 20, R.color.ink, bold = true).apply {
                setPadding(dp(8), 0, dp(8), dp(10))
                isAccessibilityHeading = true
            },
        )
        addView(Card(context).apply(rows))
        if (note != null) addView(
            text(note, 14, R.color.dim).apply {
                setPadding(dp(8), dp(10), dp(8), 0)
                setLineSpacing(0f, 1.2f)
            },
        )
    }

    private fun Card.toggle(title: String, isOn: () -> Boolean, set: (Boolean) -> Unit, refresh: Row.() -> Unit) =
        add(title, { set(!isOn()) }) {
            turn(isOn())
            refresh()
        }

    private fun Card.link(title: String, onTap: () -> Unit, refresh: Row.() -> Unit) = add(title, onTap, refresh)

    private fun Card.row(title: String, refresh: Row.() -> Unit) = add(title, null, refresh)

    private fun Card.add(title: String, onTap: (() -> Unit)?, refresh: Row.() -> Unit) {
        val row = Row(
            context, title,
            onTap?.let {
                {
                    it()
                    show()
                }
            },
        )
        addView(row)
        refreshers += { row.refresh() }
    }

    private fun below(space: Int) =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(space) }

    // ---- unlocking by itself ----

    @SuppressLint("MissingPermission") // pairedDevices() is empty without it
    private fun chooseCar() {
        val unlock = app.unlock
        val devices = unlock.pairedDevices()
        val choices = mutableListOf<Pair<String, () -> Unit>>("Ohne Bluetooth, Android Auto genügt" to ::confirmAnyCar)
        for (device in devices) {
            val connected = if (with(unlock) { device.connected }) " (verbunden)" else ""
            choices += (device.name ?: device.address) + connected to {
                unlock.choose(device)
                carChosen()
            }
        }
        if (unlock.mayUseBluetooth && devices.isEmpty()) choices += "Kein Auto gefunden, Bluetooth-Einstellungen öffnen …" to {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }
        if (!unlock.mayUseBluetooth) choices += "Auto per Bluetooth auswählen …" to {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), BLUETOOTH)
            }
        }
        AlertDialog.Builder(this).setTitle("Welches Gerät ist dein Auto?").setNegativeButton("Abbrechen", null)
            .setItems(choices.map { it.first }.toTypedArray()) { _, which -> choices[which].second() }
            .show()
    }

    private fun confirmAnyCar() {
        AlertDialog.Builder(this).setTitle("Ohne Bluetooth entsperren?")
            .setMessage(
                "Dann reicht es, dass Android Auto läuft. Wer dein Handy hat und es an ein Auto oder einen Computer mit " +
                    "Android Auto anschließen kann, kommt ohne PIN hinein.",
            )
            .setNegativeButton("Abbrechen", null)
            .setPositiveButton("Trotzdem") { _, _ ->
                app.unlock.chooseAnyCar()
                carChosen()
            }
            .show()
    }

    private fun carChosen() {
        show()
        if (!app.unlock.on) askForPin()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == BLUETOOTH && app.unlock.mayUseBluetooth) chooseCar()
        if (code == MICROPHONE && app.ears.allowed) app.ears.on = true
        // After two refusals Android doesn't ask any more, and a tap would do nothing at all.
        val refused = results.any { it != PackageManager.PERMISSION_GRANTED }
        if (refused && !shouldShowRequestPermissionRationale(permissions[0])) {
            AlertDialog.Builder(this)
                .setTitle(if (code == MICROPHONE) "Ohne Mikrofon geht das nicht" else "Ohne Bluetooth-Zugriff geht das nicht")
                .setMessage("Erlauben kannst du es in der App-Info unter „Berechtigungen“.")
                .setNegativeButton("Abbrechen", null)
                .setPositiveButton("App-Info öffnen") { _, _ -> openAppInfo() }
                .show()
        }
        show()
    }

    private fun askForPin() {
        fun field(label: String) = EditText(this).apply {
            hint = label
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
        }
        val first = field("PIN dieses Handys")
        val second = field("PIN wiederholen")
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(first)
            addView(second)
        }
        val dialog = AlertDialog.Builder(this).setTitle("PIN zum Entsperren").setView(fields)
            .setPositiveButton("Speichern", null).setNegativeButton("Abbrechen", null).create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE) // no screenshots
        dialog.show()
        // Set here, so a mistake doesn't close the dialog.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            fun wrong(field: EditText, why: String) {
                field.requestFocus() // Android shows the reason only in the field that has the cursor
                field.error = why
            }
            val pin = first.text.toString()
            when {
                pin.length !in 4..16 || !pin.all { it in '0'..'9' } -> wrong(first, "4 bis 16 Ziffern")
                pin != second.text.toString() -> wrong(second, "Stimmt nicht überein")
                !app.unlock.save(pin) -> wrong(first, "Konnte nicht gespeichert werden")
                else -> {
                    talk.solved()
                    dialog.dismiss()
                }
            }
            show()
        }
    }

    private companion object {
        const val BLUETOOTH = 1
        const val MICROPHONE = 2

        const val HELPER_NOTE = "Schalte dort „Talk to Claudia verwenden“ ein und lass die Verknüpfung aus. Deren schwebender " +
            "Knopf schaltet den Helfer ab, wenn du ihn drückst oder entfernst."
    }
}

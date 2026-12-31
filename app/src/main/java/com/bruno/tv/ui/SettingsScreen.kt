package com.bruno.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Text
import com.bruno.tv.BuildConfig
import kotlinx.coroutines.launch
import com.bruno.tv.data.Profile
import com.bruno.tv.data.ProfileStore
import com.bruno.tv.data.SubtitleRepository
import com.bruno.tv.data.UiPrefs
import com.bruno.tv.data.XtreamRepository
import kotlinx.coroutines.launch

/** Bruno TV settings drawer — account, player prefs, about + help. */
@Composable
internal fun SettingsScreen(onSwitchProfiles: () -> Unit = {}) {
    var editing by remember { mutableStateOf<Profile?>(null) }
    var accountEdit by remember { mutableStateOf(false) }
    var catFilterEdit by remember { mutableStateOf(false) }
    var osdbEdit by remember { mutableStateOf(false) }
    var nasEdit by remember { mutableStateOf(false) }
    var showDisclaimer by remember { mutableStateOf(false) }
    var animOn by remember { mutableStateOf(UiPrefs.animEnabled) }
    val fr = remember { FocusRequester() }
    val context = LocalContext.current
    // Focus-trap bookkeeping: which edge row currently holds focus.
    var topFocused by remember { mutableStateOf(false) }
    var bottomFocused by remember { mutableStateOf(false) }

    // Right-side drawer — slides in over a dim scrim; Back pops to Home.
    val slide = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(Unit) {
        slide.animateTo(0f, androidx.compose.animation.core.tween(280))
        runCatching { fr.requestFocus() }
    }

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
    Column(
        Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .width(430.dp)
            .graphicsLayer { translationX = slide.value * 430.dp.toPx() }
            .shadow(24.dp)
            .background(HisaBg)
            // Focus trap: consume D-pad keys that would move focus outside the
            // drawer — left/right always (single column), up/down at the edges.
            .onKeyEvent { ev ->
                ev.type == KeyEventType.KeyDown && when (ev.key) {
                    Key.DirectionLeft, Key.DirectionRight -> true
                    Key.DirectionUp -> topFocused
                    Key.DirectionDown -> bottomFocused
                    else -> false
                }
            }
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 26.dp, vertical = 24.dp),
    ) {
        Text(
            "Settings", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = Color.White,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Profiles, account and app info · Back ◄ to close",
            fontSize = 13.sp, color = HisaMuted,
        )
        Spacer(Modifier.height(24.dp))

        // ---------------- Profiles ----------------
        SectionTitle("Profiles")
        Box(Modifier.onFocusChanged { topFocused = it.hasFocus }) {
            SetRow(
                "Switch profile",
                "Current: ${ProfileStore.active()?.name ?: "—"} — tap to choose",
                fr = fr,
            ) { onSwitchProfiles() }
        }
        Spacer(Modifier.height(28.dp))

        // ---------------- Account (per profile) ----------------
        SectionTitle("Account — ${ProfileStore.active()?.name ?: ""}")
        SetRow(
            "Xtream account",
            when {
                XtreamRepository.m3uMode() -> "M3U playlist  ·  ${XtreamRepository.accountM3u()}"
                XtreamRepository.accountServer().isBlank() ->
                    "not set — tap to enter your Xtream details"
                else -> "${XtreamRepository.accountServer()}  ·  ${XtreamRepository.accountUser()}" +
                    if (XtreamRepository.accountIsCustom()) "  ·  custom" else "  ·  default"
            },
        ) { accountEdit = true }
        SetRow(
            "Category filter",
            XtreamRepository.catAllow()
                .takeIf { it.isNotBlank() }?.let { "only $it + unlabelled" }
                ?: "all categories — tap to limit (e.g. EN,IN)",
        ) { catFilterEdit = true }
        SetRow(
            "User info",
            "Profile name: ${ProfileStore.active()?.name ?: "—"} — tap to update",
        ) { ProfileStore.active()?.let { editing = it } }
        SetRow(
            "Subtitle downloads",
            if (SubtitleRepository.configured()) {
                "OpenSubtitles · ${SubtitleRepository.osdbUser()}" +
                    if (SubtitleRepository.osdbIsCustom()) "  ·  custom" else "  ·  default"
            } else {
                "not set — tap to enter your OpenSubtitles API key & login"
            },
        ) { osdbEdit = true }
        Spacer(Modifier.height(28.dp))

        // ---------------- Network share ----------------
        SectionTitle("Network share (NAS)")
        SetRow(
            "NAS server",
            if (com.bruno.tv.data.NasStore.configured()) {
                "\\\\${com.bruno.tv.data.NasStore.host}\\${com.bruno.tv.data.NasStore.share}" +
                    "  ·  subs → ${com.bruno.tv.data.NasStore.subDir}"
            } else {
                "not set — tap to enter server, share and login (e.g. \\\\narukullapati\\Entertainment)"
            },
        ) { nasEdit = true }
        var syncOn by remember { mutableStateOf(com.bruno.tv.data.ProfileSync.enabled) }
        ToggleRow(
            "Profile sync",
            when {
                !com.bruno.tv.data.NasStore.configured() ->
                    "off — needs the NAS server above"
                !syncOn -> "off — profiles stay on this device"
                else -> "on — profiles, settings & catalogs roam via " +
                    "\\${com.bruno.tv.data.NasStore.share}\\BrunoTV" +
                    (com.bruno.tv.data.ProfileSync.lastSync.value?.let { "  ·  $it" } ?: "")
            },
            on = syncOn && com.bruno.tv.data.NasStore.configured(),
        ) {
            syncOn = !syncOn
            com.bruno.tv.data.ProfileSync.enabled = syncOn
        }
        Spacer(Modifier.height(28.dp))

        // ---------------- Player ----------------
        SectionTitle("Player")
        ToggleRow(
            "Logo animation",
            "Bruno TV splash + player logo FX",
            on = animOn,
        ) {
            animOn = !animOn
            UiPrefs.animEnabled = animOn
        }
        Spacer(Modifier.height(28.dp))

        // ---------------- Device ----------------
        SectionTitle("Device")
        SetRow(
            "System settings",
            "Open Android TV settings — Wi-Fi, display, apps, storage",
        ) {
            runCatching {
                context.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_SETTINGS)
                )
            }
        }
        Spacer(Modifier.height(28.dp))

        // ---------------- Last row: disclaimer → modal ----------------
        SectionTitle("Legal")
        Box(Modifier.onFocusChanged { bottomFocused = it.hasFocus }) {
            SetRow(
                "Disclaimer",
                "Content responsibility & terms of use",
            ) { showDisclaimer = true }
        }
        Spacer(Modifier.height(40.dp))
    }
    }

    if (editing != null) {
        ProfileDialog(existing = editing, onClose = { editing = null })
    }
    if (catFilterEdit) {
        CatFilterDialog(onClose = { catFilterEdit = false })
    }
    if (accountEdit) {
        AccountDialog(onClose = { accountEdit = false })
    }
    if (osdbEdit) {
        OsdbDialog(onClose = { osdbEdit = false })
    }
    if (nasEdit) {
        NasDialog(onClose = { nasEdit = false })
    }
    if (showDisclaimer) {
        DisclaimerDialog(onClose = { showDisclaimer = false })
    }
}

@Composable
private fun SectionTitle(s: String) {
    Text(
        s.uppercase(), fontSize = 13.sp, fontWeight = FontWeight.Bold,
        color = HisaAccent, letterSpacing = 2.sp,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

@Composable
private fun ProfileChip(p: Profile, active: Boolean, fr: FocusRequester?, onClick: () -> Unit) {
    var f by remember { mutableStateOf(false) }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(96.dp),
    ) {
        Box(
            Modifier
                .size(72.dp)
                .clip(CircleShape)
                // Highlighted ring marks the profile currently logged in.
                .then(
                    if (active) Modifier.border(3.dp, HisaFocus, CircleShape)
                    else Modifier
                )
                .then(if (fr != null) Modifier.focusRequester(fr) else Modifier)
                .onFocusChanged { f = it.isFocused }
                .background(Color(ProfileStore.PALETTE[p.colorIdx % ProfileStore.PALETTE.size]))
                .clickable { onClick() }
                .focusable(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                p.name.firstOrNull()?.uppercase() ?: "?",
                fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = Color.White,
            )
            if (active) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(Color.Transparent)
                ) {
                    // active ring
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(HisaAccent),
                        contentAlignment = Alignment.Center,
                    ) { Text("✓", fontSize = 11.sp, color = Color.White) }
                }
            }
            if (f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.22f)),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            if (active) "${p.name} ✓" else p.name,
            fontSize = 13.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (f || active) Color.White else HisaMuted,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AddChip(onClick: () -> Unit) {
    var f by remember { mutableStateOf(false) }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(96.dp),
    ) {
        Box(
            Modifier
                .size(72.dp)
                .clip(CircleShape)
                .onFocusChanged { f = it.isFocused }
                .background(if (f) HisaFocus else HisaTile)
                .clickable { onClick() }
                .focusable(),
            contentAlignment = Alignment.Center,
        ) {
            Text("＋", fontSize = 30.sp, color = Color.White)
        }
        Spacer(Modifier.height(8.dp))
        Text("Add", fontSize = 13.sp, color = if (f) Color.White else HisaMuted)
    }
}

@Composable
private fun SetRow(
    title: String,
    sub: String,
    icon: String? = null,
    fr: FocusRequester? = null,
    onClick: () -> Unit,
) {
    var f by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .then(if (fr != null) Modifier.focusRequester(fr) else Modifier)
            .onFocusChanged { f = it.isFocused }
            .background(if (f) HisaFocus else HisaTile)
            .clickable { onClick() }
            .focusable()
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Text(
                icon, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                color = if (f) Color.White else HisaAccent,
                modifier = Modifier.width(30.dp),
            )
        }
        Column {
            Text(title, fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(
                sub, fontSize = 12.sp,
                color = if (f) Color.White.copy(alpha = 0.85f) else HisaMuted,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** SetRow with a real ON/OFF switch on the right. */
@Composable
private fun ToggleRow(title: String, sub: String, on: Boolean, onClick: () -> Unit) {
    var f by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .onFocusChanged { f = it.isFocused }
            .background(if (f) HisaFocus else HisaTile)
            .clickable { onClick() }
            .focusable()
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(
                sub, fontSize = 12.sp,
                color = if (f) Color.White.copy(alpha = 0.85f) else HisaMuted,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        // Switch track + sliding thumb.
        Box(
            Modifier
                .width(48.dp)
                .height(26.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(if (on) HisaAccent else Color(0xFF55565E))
                .padding(3.dp),
        ) {
            Box(
                Modifier
                    .align(if (on) Alignment.CenterEnd else Alignment.CenterStart)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            if (on) "ON" else "OFF", fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = if (on) Color.White else HisaMuted,
        )
    }
}

@Composable
private fun InfoRow(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(k, fontSize = 13.sp, color = HisaMuted, modifier = Modifier.width(140.dp))
        Text(v, fontSize = 13.sp, color = Color.White)
    }
}

@Composable
private fun HelpRow(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            k, fontSize = 13.sp, color = Color.White, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(190.dp),
        )
        Text(v, fontSize = 13.sp, color = HisaMuted)
    }
}

@Composable
private fun DialogField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    fr: FocusRequester? = null,
) {
    Text(label, fontSize = 11.sp, color = HisaMuted)
    Spacer(Modifier.height(4.dp))
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
        cursorBrush = SolidColor(HisaAccent),
        modifier = Modifier
            .then(if (fr != null) Modifier.focusRequester(fr) else Modifier)
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = 0.07f))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        decorationBox = { inner ->
            if (value.isEmpty()) Text(label, fontSize = 15.sp, color = HisaMuted)
            inner()
        },
    )
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun DialogBtn(label: String, accent: Boolean = false, fr: FocusRequester? = null, onClick: () -> Unit) {
    var f by remember { mutableStateOf(false) }
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .then(if (fr != null) Modifier.focusRequester(fr) else Modifier)
            .onFocusChanged { f = it.isFocused }
            .background(
                if (accent) HisaAccent
                else if (f) Color.White.copy(alpha = 0.25f)
                else Color.White.copy(alpha = 0.1f)
            )
            .clickable { onClick() }
            .focusable()
            .padding(horizontal = 18.dp, vertical = 10.dp),
    ) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
    }
}

/** Add / edit a viewer profile. */
@Composable
private fun ProfileDialog(existing: Profile?, onClose: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    val fieldFr = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier
                .width(420.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(HisaTile)
                .padding(24.dp),
        ) {
            Text(
                if (existing == null) "Add profile" else "Edit profile",
                fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White,
            )
            Spacer(Modifier.height(16.dp))
            DialogField("Name", name, { name = it }, fr = fieldFr)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DialogBtn("Save", accent = true) {
                    if (existing == null) ProfileStore.add(name) else ProfileStore.rename(existing.id, name)
                    onClose()
                }
                if (existing != null && existing.id != ProfileStore.activeId.value) {
                    DialogBtn("Switch") {
                        scope.launch {
                            com.bruno.tv.data.ProfileSync.switchTo(existing.id)
                            onClose()
                        }
                    }
                    DialogBtn("Delete") {
                        ProfileStore.remove(existing.id)
                        onClose()
                    }
                }
                DialogBtn("Cancel", onClick = onClose)
            }
        }
    }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(150)
        runCatching { fieldFr.requestFocus() }
    }
}

/** Ask before switching the active profile. */
@Composable
private fun SwitchConfirmDialog(
    target: Profile,
    onSwitched: () -> Unit = {},
    onClose: () -> Unit,
) {
    val yesFr = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier
                .width(440.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(HisaTile)
                .padding(24.dp),
        ) {
            Text(
                "Switch profile?", fontSize = 20.sp,
                fontWeight = FontWeight.Bold, color = Color.White,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                if (busy) {
                    "Syncing \"${target.name}\" with the NAS…"
                } else {
                    "Switch to \"${target.name}\"?\nContinue Watching, account and settings will change."
                },
                fontSize = 14.sp, color = Color.White.copy(alpha = 0.85f), lineHeight = 20.sp,
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DialogBtn(if (busy) "Syncing…" else "Switch", accent = true, fr = yesFr) {
                    if (busy) return@DialogBtn
                    busy = true
                    scope.launch {
                        runCatching { com.bruno.tv.data.ProfileSync.switchTo(target.id) }
                        onSwitched()
                        onClose()
                    }
                }
                DialogBtn("Cancel", onClick = onClose)
            }
        }
    }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(150)
        runCatching { yesFr.requestFocus() }
    }
}

/** "Who's watching?" — centered modal for switching profiles. */
@Composable
internal fun ProfileDrawer(onClose: () -> Unit) {
    var editing by remember { mutableStateOf<Profile?>(null) }
    var switchTarget by remember { mutableStateOf<Profile?>(null) }
    var adding by remember { mutableStateOf(false) }
    val fr = remember { FocusRequester() }
    // Focus-trap bookkeeping: which chip currently holds focus (last = Add).
    var focusedIdx by remember { mutableStateOf(0) }
    val lastIdx = ProfileStore.profiles.size
    val grow = remember { androidx.compose.animation.core.Animatable(0.92f) }
    LaunchedEffect(Unit) {
        grow.animateTo(1f, androidx.compose.animation.core.tween(220))
        kotlinx.coroutines.delay(80)
        runCatching { fr.requestFocus() }
    }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .graphicsLayer { scaleX = grow.value; scaleY = grow.value }
                .shadow(24.dp, RoundedCornerShape(20.dp))
                .clip(RoundedCornerShape(20.dp))
                .background(HisaBg)
                // Focus trap: consume D-pad keys that would leave the modal —
                // up/down always (single row), left/right at the row edges.
                .onKeyEvent { ev ->
                    ev.type == KeyEventType.KeyDown && when (ev.key) {
                        Key.DirectionUp, Key.DirectionDown -> true
                        Key.DirectionLeft -> focusedIdx <= 0
                        Key.DirectionRight -> focusedIdx >= lastIdx
                        else -> false
                    }
                }
                .padding(horizontal = 44.dp, vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "Who's watching?", fontSize = 30.sp,
                fontWeight = FontWeight.ExtraBold, color = Color.White,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Account, catalog, settings and Continue Watching are per profile",
                fontSize = 13.sp, color = HisaMuted,
            )
            Spacer(Modifier.height(28.dp))
            LazyRow(
                contentPadding = PaddingValues(vertical = 10.dp, horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(26.dp),
            ) {
                itemsIndexed(ProfileStore.profiles, key = { _, p -> p.id }) { idx, p ->
                    Box(Modifier.onFocusChanged { if (it.hasFocus) focusedIdx = idx }) {
                        ProfileChip(
                            p, active = p.id == ProfileStore.activeId.value,
                            fr = if (p.id == ProfileStore.activeId.value) fr else null,
                        ) {
                            // OK on the active profile edits it; OK elsewhere asks to switch.
                            if (p.id == ProfileStore.activeId.value) editing = p
                            else switchTarget = p
                        }
                    }
                }
                item {
                    Box(Modifier.onFocusChanged { if (it.hasFocus) focusedIdx = lastIdx }) {
                        AddChip { adding = true }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "OK on the active profile edits it · OK on others asks to switch · Back ◄ closes",
                fontSize = 11.sp, color = HisaMuted,
            )
        }
    }
    if (adding || editing != null) {
        ProfileDialog(
            existing = editing,
            onClose = { adding = false; editing = null },
        )
    }
    switchTarget?.let { p ->
        SwitchConfirmDialog(
            target = p,
            onSwitched = onClose,
            onClose = { switchTarget = null },
        )
    }
}

/** Modal disclaimer — opened from the last settings row. */
@Composable
private fun DisclaimerDialog(onClose: () -> Unit) {
    val okFr = remember { FocusRequester() }
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier
                .width(560.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(HisaTile)
                .padding(28.dp),
        ) {
            Text(
                "Disclaimer", fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold, color = Color.White,
            )
            Spacer(Modifier.height(14.dp))
            Text(
                "Bruno TV is a media player application only. It does not host, store, " +
                    "provide, sell, or distribute any TV channels, movies, series, streams, " +
                    "or other content, and it does not endorse any content source.",
                fontSize = 14.sp, color = Color.White.copy(alpha = 0.85f), lineHeight = 20.sp,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "All media is supplied by third-party services and accounts configured by " +
                    "the user. Users are solely responsible for ensuring they hold lawful " +
                    "rights and subscriptions to access the content they play, and for " +
                    "complying with the terms of their service providers and local law.",
                fontSize = 14.sp, color = Color.White.copy(alpha = 0.85f), lineHeight = 20.sp,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "The developer assumes no responsibility or liability for content accessed " +
                    "through this application or for any misuse of it.",
                fontSize = 14.sp, color = Color.White.copy(alpha = 0.85f), lineHeight = 20.sp,
            )
            Spacer(Modifier.height(18.dp))
            Row {
                DialogBtn("OK", accent = true, fr = okFr) { onClose() }
            }
        }
    }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(150)
        runCatching { okFr.requestFocus() }
    }
}

/** Edit the OpenSubtitles login — overrides the build-time key, per profile. */
@Composable
private fun OsdbDialog(onClose: () -> Unit) {
    var key by remember { mutableStateOf(SubtitleRepository.osdbApiKey()) }
    var user by remember { mutableStateOf(SubtitleRepository.osdbUser()) }
    var pass by remember { mutableStateOf(SubtitleRepository.osdbPass()) }
    var lang by remember { mutableStateOf(UiPrefs.subLang) }
    val fieldFr = remember { FocusRequester() }
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier
                .width(460.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(HisaTile)
                .padding(24.dp),
        ) {
            Text(
                "OpenSubtitles account", fontSize = 18.sp,
                fontWeight = FontWeight.Bold, color = Color.White,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "API key + login from api.opensubtitles.com — per profile",
                fontSize = 12.sp, color = HisaMuted,
            )
            Spacer(Modifier.height(14.dp))
            DialogField("API key", key, { key = it }, fr = fieldFr)
            DialogField("Username", user, { user = it })
            DialogField("Password", pass, { pass = it })
            DialogField("Subtitle language (en, te, es…)", lang, { lang = it })
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DialogBtn("Save", accent = true) {
                    if (key.isNotBlank() && user.isNotBlank()) {
                        SubtitleRepository.saveOsdb(key, user, pass)
                    }
                    UiPrefs.subLang = lang
                    onClose()
                }
                if (SubtitleRepository.osdbIsCustom()) {
                    DialogBtn(if (XtreamRepository.isPrimaryProfile()) "Use default" else "Clear") {
                        SubtitleRepository.resetOsdb()
                        onClose()
                    }
                }
                DialogBtn("Cancel", onClick = onClose)
            }
        }
    }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(150)
        runCatching { fieldFr.requestFocus() }
    }
}

/** Edit the SMB/NAS share — host, share, login and the subs folder. */
@Composable
private fun NasDialog(onClose: () -> Unit) {
    var host by remember { mutableStateOf(com.bruno.tv.data.NasStore.host) }
    var share by remember { mutableStateOf(com.bruno.tv.data.NasStore.share) }
    var user by remember { mutableStateOf(com.bruno.tv.data.NasStore.user) }
    var pass by remember { mutableStateOf(com.bruno.tv.data.NasStore.pass) }
    var domain by remember { mutableStateOf(com.bruno.tv.data.NasStore.domain) }
    var subDir by remember { mutableStateOf(com.bruno.tv.data.NasStore.subDir) }
    var status by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val fieldFr = remember { FocusRequester() }
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier
                .width(460.dp)
                .heightIn(max = 540.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(HisaTile)
                .padding(24.dp),
        ) {
            Text(
                "Network share (NAS)", fontSize = 18.sp,
                fontWeight = FontWeight.Bold, color = Color.White,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "SMB share, e.g. \\\\192.168.4.30\\Entertainment — leave " +
                    "user blank for guest access",
                fontSize = 12.sp, color = HisaMuted,
            )
            Spacer(Modifier.height(14.dp))
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                DialogField("Server (host or IP)", host, { host = it }, fr = fieldFr)
                DialogField("Share name", share, { share = it })
                DialogField("Username", user, { user = it })
                DialogField("Password", pass, { pass = it })
                DialogField("Domain (optional)", domain, { domain = it })
                DialogField("Subtitles folder", subDir, { subDir = it })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DialogBtn("Save & test", accent = true) {
                    com.bruno.tv.data.NasStore.host = host
                    com.bruno.tv.data.NasStore.share = share
                    com.bruno.tv.data.NasStore.user = user
                    com.bruno.tv.data.NasStore.pass = pass
                    com.bruno.tv.data.NasStore.domain = domain
                    com.bruno.tv.data.NasStore.subDir = subDir
                    if (com.bruno.tv.data.NasStore.configured()) {
                        testing = true; status = null
                        kotlinx.coroutines.MainScope().launch(
                            kotlinx.coroutines.Dispatchers.IO,
                        ) {
                            val r = com.bruno.tv.data.NasStore.testConnection()
                            testing = false; status = r
                        }
                    }
                }
                DialogBtn("Done", onClick = onClose)
            }
            if (testing) {
                Spacer(Modifier.height(10.dp))
                Text("Connecting…", fontSize = 12.sp, color = HisaMuted)
            }
            status?.let {
                Spacer(Modifier.height(10.dp))
                Text(
                    it, fontSize = 12.sp,
                    color = if (it.startsWith("connected")) HisaFocus else Color(0xFFEF9A9A),
                )
            }
        }
    }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(150)
        runCatching { fieldFr.requestFocus() }
    }
}

/** Category filter — comma-separated language/country prefixes (EN,IN…). */
@Composable
private fun CatFilterDialog(onClose: () -> Unit) {
    var allow by remember { mutableStateOf(XtreamRepository.catAllow()) }
    val fieldFr = remember { FocusRequester() }
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier
                .width(460.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(HisaTile)
                .padding(24.dp),
        ) {
            Text(
                "Category filter", fontSize = 18.sp,
                fontWeight = FontWeight.Bold, color = Color.White,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Keep only categories starting with these codes; categories " +
                    "with no language/country prefix are always shown.",
                fontSize = 12.sp, color = HisaMuted,
            )
            Spacer(Modifier.height(14.dp))
            DialogField("Allowed codes (e.g. EN,IN)", allow, { allow = it }, fr = fieldFr)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DialogBtn("Save", accent = true) {
                    XtreamRepository.saveCatAllow(allow)
                    onClose()
                }
                if (allow.isNotBlank()) {
                    DialogBtn("Show all") {
                        XtreamRepository.saveCatAllow("")
                        onClose()
                    }
                }
                DialogBtn("Cancel", onClick = onClose)
            }
        }
    }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(150)
        runCatching { fieldFr.requestFocus() }
    }
}

/** Edit the Xtream login — overrides the build-time account. */
@Composable
private fun AccountDialog(onClose: () -> Unit) {
    var server by remember { mutableStateOf(XtreamRepository.accountServer()) }
    var user by remember { mutableStateOf(XtreamRepository.accountUser()) }
    var pass by remember { mutableStateOf(XtreamRepository.accountPass()) }
    var m3u by remember { mutableStateOf(XtreamRepository.accountM3u()) }
    val fieldFr = remember { FocusRequester() }
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier
                .width(460.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(HisaTile)
                .padding(24.dp),
        ) {
            Text(
                "Xtream account", fontSize = 18.sp,
                fontWeight = FontWeight.Bold, color = Color.White,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Catalog refreshes on next ⟳ Refresh", fontSize = 12.sp, color = HisaMuted,
            )
            Spacer(Modifier.height(14.dp))
            DialogField("Server URL (http://host:port)", server, { server = it }, fr = fieldFr)
            DialogField("Username", user, { user = it })
            DialogField("Password", pass, { pass = it })
            DialogField("M3U playlist URL (optional — overrides API)", m3u, { m3u = it })
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DialogBtn("Save", accent = true) {
                    if (m3u.isNotBlank() || (server.isNotBlank() && user.isNotBlank())) {
                        XtreamRepository.saveAccount(server, user, pass, m3u)
                    }
                    onClose()
                }
                if (XtreamRepository.accountIsCustom()) {
                    DialogBtn(if (XtreamRepository.isPrimaryProfile()) "Use default" else "Clear") {
                        XtreamRepository.resetAccount()
                        onClose()
                    }
                }
                DialogBtn("Cancel", onClick = onClose)
            }
        }
    }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(150)
        runCatching { fieldFr.requestFocus() }
    }
}

/** About modal — credits, version and build info. */
@Composable
internal fun AboutDialog(onClose: () -> Unit) {
    val okFr = remember { FocusRequester() }
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier
                .width(520.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(HisaTile)
                .padding(28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(
                        com.bruno.tv.R.drawable.bruno,
                    ),
                    contentDescription = null,
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(14.dp)),
                )
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(
                        "Bruno TV", fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold, color = Color.White,
                    )
                    Text(
                        "v${BuildConfig.VERSION_NAME}", fontSize = 13.sp, color = HisaMuted,
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .padding(horizontal = 18.dp, vertical = 14.dp),
            ) {
                Column {
                    Text(
                        "Harikrishna Narukullapati",
                        fontSize = 15.sp, color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text("Founder of this platform", fontSize = 13.sp, color = HisaMuted)
                    Text(
                        "www.narukullapati.com",
                        fontSize = 13.sp, color = HisaAccent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "Bruno TV is a community-driven media player created solely for " +
                    "educational and personal use. It provides a simple way to browse " +
                    "and play content from services you configure yourself.",
                fontSize = 13.sp, color = HisaMuted, lineHeight = 19.sp,
            )
            Spacer(Modifier.height(16.dp))
            InfoRow("Version", "v${BuildConfig.VERSION_NAME}")
            InfoRow("Package", BuildConfig.APPLICATION_ID)
            InfoRow("Player", "ExoPlayer (Media3) · OpenSubtitles · Xtream")
            Spacer(Modifier.height(18.dp))
            Row { DialogBtn("Done", accent = true, fr = okFr) { onClose() } }
        }
    }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(150)
        runCatching { okFr.requestFocus() }
    }
}

/** Help modal — remote buttons and player-control reference, scrollable. */
@Composable
internal fun HelpDialog(onClose: () -> Unit) {
    val okFr = remember { FocusRequester() }
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier
                .width(560.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(HisaTile)
                .padding(28.dp),
        ) {
            Text(
                "Help", fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold, color = Color.White,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Remote buttons and player controls",
                fontSize = 13.sp, color = HisaMuted,
            )
            Spacer(Modifier.height(14.dp))
            Column(
                Modifier
                    .heightIn(max = 430.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                HelpRow("D-Pad", "Navigate · OK selects / play-pauses")
                HelpRow("◀ ▶ while playing", "Skip back / forward 10 seconds · ↓ reaches buttons")
                HelpRow("CC button", "Search + download subtitles for this title")
                HelpRow("Aspect button", "Cycle fit / zoom / fill")
                HelpRow("Speed button", "Playback speed 0.75x / 1x / 1.25x / 1.5x / 2x")
                HelpRow("A-B button", "Mark A then B to loop a scene · third press clears")
                HelpRow("Moon button", "Sleep timer 15 / 30 / 45 / 60 min")
                HelpRow("Lock button", "Freeze all controls · BACK unlocks")
                HelpRow("Top-right pill", "Minutes elapsed · minutes left — always on")
                HelpRow("Back", "Hide controls or go back · on Home asks to exit")
                HelpRow("Trailer", "Movie details → Trailer searches YouTube")
                HelpRow("Rail categories", "Pick a category on the left · ▶ opens its items")
                HelpRow("Search bar", "Type on any section screen to find items")
            }
            Spacer(Modifier.height(18.dp))
            Row { DialogBtn("Done", accent = true, fr = okFr) { onClose() } }
        }
    }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(150)
        runCatching { okFr.requestFocus() }
    }
}

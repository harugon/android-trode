package com.harugon.trode.ui.screens

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.harugon.trode.BuildConfig
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.service.RecordingPermissions
import com.harugon.trode.service.WarningType
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.analytics.AnalyticsEvent
import com.harugon.trode.analytics.AnalyticsEvent.Step
import com.harugon.trode.analytics.AnalyticsEvent.StepResult
import com.harugon.trode.analytics.LocalAnalytics
import com.harugon.trode.onboarding.SetupStep
import com.harugon.trode.ui.OnboardingViewModel
import com.harugon.trode.ui.components.RegionChoiceFields
import com.harugon.trode.ui.components.regionSuggestionAction
import com.harugon.trode.ui.components.regionSuggestionBody
import com.harugon.trode.ui.components.regionSuggestionTitle
import com.harugon.trode.ui.components.rememberRegionChoice

/**
 * 初回の案内（記録を安定して続けるための権限と端末の設定を、1つずつ説明しながら許可してもらう）
 *
 * 設定 → 記録とセンサー → 「記録の権限とバッテリー」からも開ける。
 *
 * @param firstRun 初回の案内か（どの段階で止まる人が多いかを、同意した人だけ計測する。設定から開いたときは数えない）
 */
@Composable
fun OnboardingScreen(
    onFinish: () -> Unit,
    viewModel: OnboardingViewModel = hiltViewModel(),
    firstRun: Boolean = false
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val step by viewModel.step.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var showPrivacy by rememberSaveable { mutableStateOf(false) }
    var denied by rememberSaveable { mutableStateOf(false) }
    // 端末の設定を開いた手順。戻ってきても済みと確かめられないときに、同じボタンだけを出し続けず、先へ進めるようにする
    var opened by rememberSaveable { mutableStateOf<SetupStep?>(null) }
    val region by viewModel.region.collectAsStateWithLifecycle()
    val regionChoice = rememberRegionChoice(region, viewModel.isMetered)
    val warning by viewModel.locationWarning.collectAsStateWithLifecycle()
    if (showPrivacy) {
        BackHandler { showPrivacy = false }
        PrivacyScreen { showPrivacy = false }
        return
    }

    // 設定画面から戻ったら読み直す
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }

    val analytics = LocalAnalytics.current
    fun track(step: Step, result: StepResult) {
        if (firstRun) analytics(AnalyticsEvent.SetupStep(step, result))
    }

    fun finish() {
        track(Step.FINISH, if (viewModel.state.value.recording) StepResult.DONE else StepResult.SKIPPED)
        viewModel.finish()
        onFinish()
    }

    fun advance() {
        viewModel.refresh()
        // はじめには、見たら済みとする
        val done = step == SetupStep.WELCOME || viewModel.state.value.isDone(step)
        track(stepOf(step), if (done) StepResult.DONE else StepResult.SKIPPED)
        if (viewModel.next() == null) finish()
    }

    fun open(intent: Intent) {
        opened = step
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            context.startActivity(viewModel.appDetailsIntent())
        }
    }

    val foregroundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        viewModel.refresh()
        denied = !viewModel.state.value.isDone(SetupStep.LOCATION)
        if (denied) track(Step.LOCATION, StepResult.DENIED) else advance()
    }
    val singleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.refresh()
        advance()
    }

    val steps = state.steps
    val scroll = rememberScrollState()
    LaunchedEffect(step) {
        track(stepOf(step), StepResult.SHOWN)
        scroll.scrollTo(0)
    }
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp)) {
            LinearProgressIndicator(
                progress = { (steps.indexOf(step) + 1f) / steps.size },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                "${steps.indexOf(step) + 1} / ${steps.size}　${step.label}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(24.dp))

            Column(
                modifier = Modifier.weight(1f).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                when (step) {
                    SetupStep.WELCOME -> StepBody(
                        Icons.Default.Shield,
                        txt(R.string.your_footprints_recorded_for_you),
                        txt(R.string.trode_automatically_records_the_routes) +
                                (if (BuildConfig.DROPBOX_APP_KEY.isNotEmpty()) txt(R.string.saves_to_dropbox) else "") +
                                txt(R.string.and_sends_webhooks),
                        done = false
                    )
                    SetupStep.LOCATION -> StepBody(
                        Icons.Default.LocationOn,
                        txt(R.string.allow_location_and_physical_activity_2),
                        txt(R.string.trode_records_where_you_are_location_and),
                        done = state.isDone(SetupStep.LOCATION),
                        notice = RecordingPermissions.LOCATION_DISCLOSURE
                    )
                    SetupStep.NOTIFICATIONS -> StepBody(
                        Icons.Default.Notifications,
                        txt(R.string.allow_notifications),
                        txt(R.string.shows_in_the_notification_area_that),
                        done = state.isDone(SetupStep.NOTIFICATIONS)
                    )
                    SetupStep.BACKGROUND -> StepBody(
                        Icons.Default.MyLocation,
                        txt(R.string.allow_location_all_the_time),
                        txt(R.string.this_is_needed_to_resume_recording_after),
                        done = state.isDone(SetupStep.BACKGROUND),
                        notice = RecordingPermissions.LOCATION_DISCLOSURE
                    )
                    SetupStep.BATTERY -> StepBody(
                        Icons.Default.BatteryChargingFull,
                        txt(R.string.remove_battery_restrictions),
                        // 2つの設定があるので、残っているほうだけを案内する（同じ画面に戻って見えないように）
                        if (state.ignoringBatteryOptimizations && state.backgroundRestricted) {
                            txt(R.string.battery_optimization_is_already_off_one)
                        } else {
                            txt(R.string.while_battery_optimization_is_on_for)
                        } +
                                txt(R.string.you_can_see_how_much_battery_recording),
                        done = state.isDone(SetupStep.BATTERY)
                    )
                    SetupStep.MAKER -> StepBody(
                        Icons.Default.PhoneAndroid,
                        txt(R.string.sleep_settings_on_galaxy),
                        txt(R.string.galaxy_devices_may_automatically_put) +
                                if (state.makerConfirmed) "" else txt(R.string.the_app_cant_check_this_setting_tap_done),
                        done = state.isDone(SetupStep.MAKER)
                    )
                    SetupStep.REGION -> {
                        StepBody(
                            Icons.Default.Storefront,
                            regionSuggestionTitle(region),
                            regionSuggestionBody(region),
                            done = state.isDone(SetupStep.REGION)
                        )
                        if (!state.isDone(SetupStep.REGION)) RegionChoiceFields(regionChoice)
                    }
                    SetupStep.START -> StepBody(
                        Icons.Default.PlayCircle,
                        if (state.recording) txt(R.string.recording_started) else txt(R.string.start_recording),
                        if (state.recording) {
                            txt(R.string.everything_is_ready_the_timeline_appears)
                        } else {
                            txt(R.string.you_can_also_start_recording_later_from)
                        },
                        done = state.recording
                    )
                }

                if (step == SetupStep.WELCOME) {
                    TextButton(onClick = { showPrivacy = true }) { Text(txt(R.string.see_what_is_sent)) }
                } else {
                    if (step == SetupStep.START && !state.recording) {
                        warning?.takeIf { it.type == WarningType.SERVICE_START_FAILED }?.let {
                            Text(it.message, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    val unconfirmed = step == SetupStep.BACKGROUND || (step == SetupStep.BATTERY && !state.ignoringBatteryOptimizations)
                    if (unconfirmed && opened == step && !state.isDone(step)) {
                        Text(txt(R.string.the_setting_cant_be_confirmed_yet_you))
                    }
                    if (step == SetupStep.LOCATION && denied && !state.isDone(step)) {
                        Text(txt(R.string.you_can_change_permissions_that_arent))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        steps.filter { it != SetupStep.WELCOME }.forEach { s ->
                            val done = state.isDone(s)
                            val status = when {
                                done -> txt(R.string.done)
                                s == step -> txt(R.string.set_up)
                                else -> txt(R.string.not_done)
                            }
                            Row(
                                modifier = Modifier.semantics(mergeDescendants = true) { stateDescription = status },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    if (done) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                    contentDescription = null,
                                    tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    s.label + if (s.required) txt(R.string.required) else if (s != SetupStep.START) txt(R.string.optional) else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (s == step) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (step == SetupStep.START && !state.recording && state.isDone(SetupStep.LOCATION)) {
                    TextButton(onClick = ::finish) { Text(txt(R.string.continue_without_recording)) }
                } else if (step == SetupStep.LOCATION && !state.isDone(step)) {
                    TextButton(onClick = {
                        track(Step.LOCATION, StepResult.SKIPPED)
                        viewModel.goTo(SetupStep.START)
                    }) { Text(txt(R.string.later_2)) }
                } else if (step != SetupStep.WELCOME && step != SetupStep.START && !state.isDone(step)) {
                    TextButton(onClick = {
                        if (step == SetupStep.REGION) viewModel.declineRegion()
                        advance()
                    }) { Text(if (opened == step && step != SetupStep.MAKER) txt(R.string.next) else txt(R.string.later_2)) }
                }
                if (step != SetupStep.START && state.isDone(step)) {
                    // 端末ごとの設定は、答えたあとも開き直せるようにする
                    if (step == SetupStep.MAKER) TextButton(onClick = { open(viewModel.settingsIntent()) }) { Text(txt(R.string.open_settings)) }
                    Button(onClick = ::advance) { Text(txt(R.string.next)) }
                }
                when (step) {
                    SetupStep.WELCOME -> Button(onClick = ::advance) { Text(txt(R.string.get_started)) }
                    SetupStep.LOCATION -> if (!state.isDone(step)) Button(onClick = {
                        if (denied) open(viewModel.appDetailsIntent())
                        else foregroundLauncher.launch(RecordingPermissions.requestForMissing(context))
                    }) { Text(if (denied) txt(R.string.open_device_settings) else txt(R.string.allow_2)) }
                    SetupStep.NOTIFICATIONS -> if (!state.isDone(step)) Button(onClick = {
                        singleLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }) { Text(txt(R.string.allow_2)) }
                    SetupStep.BACKGROUND -> if (!state.isDone(step)) Button(onClick = {
                        if (state.locationGranted) singleLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                        else open(viewModel.appDetailsIntent())
                    }) { Text(if (opened == step) txt(R.string.set_up_again) else txt(R.string.set_up_2)) }
                    SetupStep.BATTERY -> if (!state.isDone(step)) Button(onClick = {
                        open(if (!state.ignoringBatteryOptimizations) viewModel.batteryIntent() else viewModel.appDetailsIntent())
                    }) {
                        Text(when {
                            state.ignoringBatteryOptimizations -> txt(R.string.open_app_info)
                            opened == step -> txt(R.string.set_up_again)
                            else -> txt(R.string.set_up_2)
                        })
                    }
                    // 済んだかを確かめられないので、開いたあとは「設定した」と答えて進んでもらう
                    SetupStep.MAKER -> if (!state.isDone(step)) {
                        if (opened == step) {
                            TextButton(onClick = { open(viewModel.settingsIntent()) }) { Text(txt(R.string.open_settings)) }
                            Button(onClick = { viewModel.confirmMaker(); advance() }) { Text(txt(R.string.done_2)) }
                        } else {
                            TextButton(onClick = { viewModel.confirmMaker(); advance() }) { Text(txt(R.string.done_2)) }
                            Button(onClick = { open(viewModel.settingsIntent()) }) { Text(txt(R.string.open_settings)) }
                        }
                    }
                    // 裏で受け取るので、待たずに先へ進む
                    SetupStep.REGION -> if (!state.isDone(step)) Button(enabled = regionChoice.canAccept, onClick = {
                        viewModel.acceptRegion(regionChoice.chosen, regionChoice.allowMetered)
                        advance()
                    }) { Text(regionSuggestionAction(region)) }
                    SetupStep.START -> if (!state.recording && state.isDone(SetupStep.LOCATION)) {
                        Button(onClick = {
                            if (viewModel.startRecording()) track(Step.START, StepResult.DONE)
                        }) { Text(txt(R.string.start_recording)) }
                    } else {
                        Button(onClick = ::finish) { Text(if (state.recording) txt(R.string.go_to_timeline) else txt(R.string.start_later)) }
                    }
                }
            }
        }
    }
}

private fun stepOf(step: SetupStep): Step = when (step) {
    SetupStep.WELCOME -> Step.WELCOME
    SetupStep.LOCATION -> Step.LOCATION
    SetupStep.NOTIFICATIONS -> Step.NOTIFICATIONS
    SetupStep.BACKGROUND -> Step.BACKGROUND
    SetupStep.BATTERY -> Step.BATTERY
    SetupStep.MAKER -> Step.MAKER
    SetupStep.REGION -> Step.REGION
    SetupStep.START -> Step.START
}

/** @param notice 許可を求める前に必ず読んでもらう説明（本文より先に、囲んで目立たせる） */
@Composable
private fun StepBody(icon: ImageVector, title: String, body: String, done: Boolean, notice: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (done) Icons.Default.CheckCircle else icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(32.dp)
            )
        }
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        if (notice != null) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                shape = MaterialTheme.shapes.large
            ) {
                Text(
                    notice,
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Text(body, style = MaterialTheme.typography.bodyLarge)
        if (done) {
            Text(txt(R.string.already_set_up), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

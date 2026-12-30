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
                        "きょうの踏み跡を、自動で。",
                        "Trode は、通った道といた場所を自動で記録し、1日の地図とタイムラインにします。記録はいつでも停止・削除できます。\n\n" +
                                "記録は端末に保存します。地図や住所などの取得で外部と通信します。" +
                                "設定に応じて、経路の判定、" +
                                (if (BuildConfig.DROPBOX_APP_KEY.isNotEmpty()) "Dropbox への保存、" else "") +
                                "Webhook 送信も行います。",
                        done = false
                    )
                    SetupStep.LOCATION -> StepBody(
                        Icons.Default.LocationOn,
                        "位置情報と身体活動の許可",
                        "どこにいたか（位置情報）と、歩く・乗り物に乗るなどの動き（身体活動）を記録に使います。" +
                                "記録には両方の許可が必要です。\n\nおおよその位置でも記録できます。正確な位置を許可すると、滞在場所や経路がより詳しくなります。",
                        done = state.isDone(SetupStep.LOCATION),
                        notice = RecordingPermissions.LOCATION_DISCLOSURE
                    )
                    SetupStep.NOTIFICATIONS -> StepBody(
                        Icons.Default.Notifications,
                        "通知の許可",
                        "記録中であることを通知欄に表示し、記録が途切れそうなときにお知らせします。" +
                                "許可しなくても記録はできますが、止まったときに気づけません。",
                        done = state.isDone(SetupStep.NOTIFICATIONS)
                    )
                    SetupStep.BACKGROUND -> StepBody(
                        Icons.Default.MyLocation,
                        "位置情報を「常に許可」",
                        "端末を再起動したあと（自動の再起動を含む）、アプリを開かなくても記録を再開するために必要です。\n\n" +
                                "次の画面で「常に許可」を選んでください。",
                        done = state.isDone(SetupStep.BACKGROUND),
                        notice = RecordingPermissions.LOCATION_DISCLOSURE
                    )
                    SetupStep.BATTERY -> StepBody(
                        Icons.Default.BatteryChargingFull,
                        "バッテリーの制限をなくす",
                        // 2つの設定があるので、残っているほうだけを案内する（同じ画面に戻って見えないように）
                        if (state.ignoringBatteryOptimizations && state.backgroundRestricted) {
                            "最適化の対象からは外れています。あと1つ、アプリ情報の「バッテリー」が「制限」になっているので、" +
                                    "「制限なし」にしてください。\n\n"
                        } else {
                            "バッテリーの最適化の対象のままだと、しばらくするとシステムが記録を止めることがあります。" +
                                    "「許可」を選んで、このアプリを最適化の対象から外してください。\n\n"
                        } +
                                "記録中の電池の減り方は、設定 → 記録の確認と診断 で確認できます。",
                        done = state.isDone(SetupStep.BATTERY)
                    )
                    SetupStep.MAKER -> StepBody(
                        Icons.Default.PhoneAndroid,
                        "Galaxy のスリープ設定",
                        "Galaxy では、使っていないアプリを自動で「スリープ」にして記録を止めることがあります。\n\n" +
                                "設定 → バッテリー → バックグラウンド使用の制限 で、このアプリが「スリープ中のアプリ」" +
                                "「ディープスリープ中のアプリ」に入っていないか確認し、「スリープしないアプリ」に追加してください。" +
                                if (state.makerConfirmed) "" else "\n\nこの設定はアプリから確認できません。済んだら「設定した」を押してください。",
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
                        if (state.recording) "記録を始めました" else "記録を始める",
                        if (state.recording) {
                            "準備ができました。タイムラインは、しばらく動いたり滞在したりすると表示されます。\n\n" +
                                    "記録が途切れたときは、タイムラインに理由と一緒に表示します。"
                        } else {
                            "記録はあとからでも、タイムラインの画面や設定から始められます。"
                        },
                        done = state.recording
                    )
                }

                if (step == SetupStep.WELCOME) {
                    TextButton(onClick = { showPrivacy = true }) { Text("送信する情報を確認") }
                } else {
                    if (step == SetupStep.START && !state.recording) {
                        warning?.takeIf { it.type == WarningType.SERVICE_START_FAILED }?.let {
                            Text(it.message, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    val unconfirmed = step == SetupStep.BACKGROUND || (step == SetupStep.BATTERY && !state.ignoringBatteryOptimizations)
                    if (unconfirmed && opened == step && !state.isDone(step)) {
                        Text("まだ設定が確認できません。あとから、設定 → 記録とセンサー で変えられるので、このまま次へ進めます。")
                    }
                    if (step == SetupStep.LOCATION && denied && !state.isDone(step)) {
                        Text("許可されていない項目は、端末の設定で変更できます。")
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        steps.filter { it != SetupStep.WELCOME }.forEach { s ->
                            val done = state.isDone(s)
                            val status = when {
                                done -> "完了"
                                s == step -> "設定中"
                                else -> "未完了"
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
                                    s.label + if (s.required) "（必須）" else if (s != SetupStep.START) "（任意）" else "",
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
                    TextButton(onClick = ::finish) { Text("記録せずに進む") }
                } else if (step == SetupStep.LOCATION && !state.isDone(step)) {
                    TextButton(onClick = {
                        track(Step.LOCATION, StepResult.SKIPPED)
                        viewModel.goTo(SetupStep.START)
                    }) { Text("あとで") }
                } else if (step != SetupStep.WELCOME && step != SetupStep.START && !state.isDone(step)) {
                    TextButton(onClick = {
                        if (step == SetupStep.REGION) viewModel.declineRegion()
                        advance()
                    }) { Text(if (opened == step && step != SetupStep.MAKER) "次へ" else "あとで") }
                }
                if (step != SetupStep.START && state.isDone(step)) {
                    // 端末ごとの設定は、答えたあとも開き直せるようにする
                    if (step == SetupStep.MAKER) TextButton(onClick = { open(viewModel.settingsIntent()) }) { Text("設定を開く") }
                    Button(onClick = ::advance) { Text("次へ") }
                }
                when (step) {
                    SetupStep.WELCOME -> Button(onClick = ::advance) { Text("はじめる") }
                    SetupStep.LOCATION -> if (!state.isDone(step)) Button(onClick = {
                        if (denied) open(viewModel.appDetailsIntent())
                        else foregroundLauncher.launch(RecordingPermissions.requestForMissing(context))
                    }) { Text(if (denied) "端末の設定を開く" else "許可する") }
                    SetupStep.NOTIFICATIONS -> if (!state.isDone(step)) Button(onClick = {
                        singleLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }) { Text("許可する") }
                    SetupStep.BACKGROUND -> if (!state.isDone(step)) Button(onClick = {
                        if (state.locationGranted) singleLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                        else open(viewModel.appDetailsIntent())
                    }) { Text(if (opened == step) "もう一度設定する" else "設定する") }
                    SetupStep.BATTERY -> if (!state.isDone(step)) Button(onClick = {
                        open(if (!state.ignoringBatteryOptimizations) viewModel.batteryIntent() else viewModel.appDetailsIntent())
                    }) {
                        Text(when {
                            state.ignoringBatteryOptimizations -> "アプリ情報を開く"
                            opened == step -> "もう一度設定する"
                            else -> "設定する"
                        })
                    }
                    // 済んだかを確かめられないので、開いたあとは「設定した」と答えて進んでもらう
                    SetupStep.MAKER -> if (!state.isDone(step)) {
                        if (opened == step) {
                            TextButton(onClick = { open(viewModel.settingsIntent()) }) { Text("設定を開く") }
                            Button(onClick = { viewModel.confirmMaker(); advance() }) { Text("設定した") }
                        } else {
                            TextButton(onClick = { viewModel.confirmMaker(); advance() }) { Text("設定した") }
                            Button(onClick = { open(viewModel.settingsIntent()) }) { Text("設定を開く") }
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
                        }) { Text("記録を始める") }
                    } else {
                        Button(onClick = ::finish) { Text(if (state.recording) "タイムラインへ" else "あとで始める") }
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
            Text("設定済みです", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

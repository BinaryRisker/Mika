package com.wangzan101.mika.duty

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.duty.HealthReason
import com.wangzan101.mika.core.duty.PackageBan
import com.wangzan101.mika.core.duty.SecretHandles
import com.wangzan101.mika.core.duty.SendAllow
import com.wangzan101.mika.core.duty.SmsMessage
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.StateCard
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.theme.MikaIcons

/** 无障碍、电池或助手没在跑时只写一条。都好时什么都不显示。熔断暂停共用这一行。 */
@Composable
fun DutyStatusRow() {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    val health = remember(revision) { DutyRuntime.health(context) }
    val paused = remember(revision) { DutyRuntime.fusePaused(context) }
    if (!paused && health == null) return
    val title = if (paused) stringResource(R.string.duty_fuse_paused) else stringResource(healthText(health!!))
    val subtitle = if (paused && health != null) stringResource(healthText(health)) else null
    StateCard(MikaIcons.Power, title, subtitle, tone = TileTone.Warn) {
        if (paused) TextButton(onClick = {
            DutyRuntime.resume(context)
            revision++
        }) { Text(stringResource(R.string.duty_fuse_continue)) }
    }
}

/** 个人助手上的值班编辑：意图、留稿、允许名单、密钥和短信。不另开一页。 */
@Composable
fun DutyEditors() {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    val rules = remember(revision) { DutyRuntime.rules(context) }
    val holds = remember(revision) { DutyRuntime.pending(context) }
    val secrets = remember(revision) { ScriptSecretStore(context).names() }
    val senders = remember(revision) { DutyRuntime.smsSenders(context) }
    val smsOn = remember(revision) { DutyRuntime.smsEnabled(context) }
    var intent by remember(revision) { mutableStateOf(DutyRuntime.intentText(context)) }
    var intentNote by remember { mutableStateOf("") }
    var pkg by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var ban by remember { mutableStateOf("") }
    var secretName by remember { mutableStateOf("") }
    var secretValue by remember { mutableStateOf("") }
    var secretNote by remember { mutableStateOf("") }
    var sender by remember { mutableStateOf("") }
    var digest by remember { mutableStateOf<List<SmsMessage>>(emptyList()) }
    val calendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val sms = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) digest = SmsInbox.digest(context)
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        GroupLabel(stringResource(R.string.duty_section))
        FooterNote(stringResource(R.string.duty_morning_note))
        TextButton(onClick = { calendar.launch(Manifest.permission.READ_CALENDAR) }) {
            Text(stringResource(R.string.duty_calendar_allow))
        }
        GroupCard {
            OutlinedTextField(
                intent, { intent = it },
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                label = { Text(stringResource(R.string.duty_intent_title)) },
                supportingText = { Text(stringResource(R.string.duty_intent_hint)) },
                singleLine = true,
            )
            ListRow(MikaIcons.Check, stringResource(R.string.duty_intent_save), onClick = {
                intentNote = if (DutyRuntime.saveIntent(context, intent)) context.getString(R.string.duty_intent_saved) else ""
                revision++
            })
        }
        if (intentNote.isNotBlank()) FooterNote(intentNote)
        if (holds.isNotEmpty()) {
            GroupLabel(stringResource(R.string.duty_hold_title))
            GroupCard {
                holds.forEachIndexed { index, card ->
                    ListRow(MikaIcons.Up, card.title.ifBlank { card.action.name }, subtitle = card.body.take(80), first = index == 0) {
                        TextButton(onClick = { DutyRuntime.confirm(context, card.askId, true); revision++ }) {
                            Text(stringResource(R.string.duty_hold_agree))
                        }
                        TextButton(onClick = { DutyRuntime.confirm(context, card.askId, false); revision++ }) {
                            Text(stringResource(R.string.duty_hold_deny))
                        }
                    }
                }
            }
        }
        GroupLabel(stringResource(R.string.duty_allow_title))
        FooterNote(stringResource(R.string.duty_allow_sub))
        GroupCard {
            rules.allow.forEachIndexed { index, row ->
                ListRow(MikaIcons.Check, row.target, subtitle = row.packageName, first = index == 0, onClick = {
                    DutyRuntime.updateRules(context, rules.copy(allow = rules.allow.filterNot { it == row }))
                    revision++
                }) { Text(stringResource(R.string.duty_remove)) }
            }
            OutlinedTextField(pkg, { pkg = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                label = { Text(stringResource(R.string.duty_allow_package)) }, singleLine = true)
            OutlinedTextField(target, { target = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                label = { Text(stringResource(R.string.duty_allow_target)) }, singleLine = true)
            ListRow(MikaIcons.Plus, stringResource(R.string.duty_allow_add), onClick = {
                val name = target.trim()
                val app = pkg.trim()
                if (name.length >= 2 && app.contains('.')) {
                    DutyRuntime.updateRules(context, rules.copy(allow = rules.allow + SendAllow(app, name)))
                    pkg = ""; target = ""; revision++
                }
            })
        }
        GroupLabel(stringResource(R.string.duty_ban_title))
        GroupCard {
            rules.bans.forEachIndexed { index, row ->
                ListRow(MikaIcons.Close, row.packageName, first = index == 0, onClick = {
                    DutyRuntime.updateRules(context, rules.copy(bans = rules.bans.filterNot { it == row }))
                    revision++
                }) { Text(stringResource(R.string.duty_remove)) }
            }
            OutlinedTextField(ban, { ban = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                label = { Text(stringResource(R.string.duty_allow_package)) }, singleLine = true)
            ListRow(MikaIcons.Close, stringResource(R.string.duty_ban_add), onClick = {
                val app = ban.trim()
                if (app.contains('.')) {
                    DutyRuntime.updateRules(context, rules.copy(bans = rules.bans + PackageBan(app, send = true, delete = true, pay = true)))
                    ban = ""; revision++
                }
            })
        }
        GroupLabel(stringResource(R.string.duty_secret_title))
        GroupCard {
            secrets.forEachIndexed { index, name ->
                ListRow(MikaIcons.Lock, name, first = index == 0, onClick = {
                    ScriptSecretStore(context).remove(name)
                    revision++
                }) { Text(stringResource(R.string.duty_remove)) }
            }
            OutlinedTextField(secretName, { secretName = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                label = { Text(stringResource(R.string.duty_secret_name)) }, singleLine = true)
            OutlinedTextField(secretValue, { secretValue = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                label = { Text(stringResource(R.string.duty_secret_value)) }, singleLine = true)
            ListRow(MikaIcons.Lock, stringResource(R.string.duty_secret_add), onClick = {
                val name = secretName.trim()
                if (SecretHandles.nameOk(name) && ScriptSecretStore(context).put(name, secretValue)) {
                    secretValue = ""
                    secretNote = context.getString(R.string.duty_secret_saved)
                    revision++
                }
            })
        }
        if (secretNote.isNotBlank()) FooterNote(secretNote)
        GroupLabel(stringResource(R.string.duty_sms_title))
        FooterNote(stringResource(R.string.duty_sms_sub))
        GroupCard {
            ListRow(MikaIcons.Message, stringResource(R.string.duty_sms_enable), first = true, onClick = {
                DutyRuntime.setSmsEnabled(context, !smsOn); revision++
            }) {
                MikaSwitch(smsOn, { DutyRuntime.setSmsEnabled(context, it); revision++ })
            }
            senders.forEach { row ->
                ListRow(MikaIcons.Message, row, onClick = {
                    DutyRuntime.setSmsSenders(context, senders - row); revision++
                }) { Text(stringResource(R.string.duty_remove)) }
            }
            OutlinedTextField(sender, { sender = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                label = { Text(stringResource(R.string.duty_sms_sender)) }, singleLine = true)
            ListRow(MikaIcons.Plus, stringResource(R.string.duty_allow_add), onClick = {
                val who = sender.trim()
                if (who.isNotEmpty()) {
                    DutyRuntime.setSmsSenders(context, senders + who)
                    sender = ""; revision++
                }
            })
            ListRow(MikaIcons.Search, stringResource(R.string.duty_sms_read), onClick = {
                if (context.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) digest = SmsInbox.digest(context)
                else sms.launch(Manifest.permission.READ_SMS)
            })
        }
        digest.forEach { message -> FooterNote(message.sender + " " + message.text) }
    }
}

private fun healthText(reason: HealthReason) = when (reason) {
    HealthReason.AccessibilityUnbound -> R.string.duty_health_a11y
    HealthReason.BatteryRestricted -> R.string.duty_health_battery
    HealthReason.AssistantNotRunning -> R.string.duty_health_assistant
}

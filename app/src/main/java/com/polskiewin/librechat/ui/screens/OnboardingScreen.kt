package com.polskiewin.librechat.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.polskiewin.librechat.model.SignupResult
import com.polskiewin.librechat.ui.LibreChatUiState
import com.polskiewin.librechat.ui.components.copyToClipboard
import com.polskiewin.librechat.ui.components.readClipboardText
import com.polskiewin.librechat.ui.theme.LibreChatPalette
import com.polskiewin.librechat.util.BiometricVault

@Composable
fun OnboardingScreen(
    ui: LibreChatUiState,
    onSignUp: (username: String, displayName: String, passphrase: String, pronouns: String, bio: String) -> Unit,
    onLoginUnlock: (passphrase: String) -> Unit,
    onImportPhrase: (phrase: String, username: String, displayName: String, newPassphrase: String) -> Unit,
    onImportBackup: (armored: String, backupPass: String, localPass: String, username: String, displayName: String) -> Unit,
    onDismissSignupVault: () -> Unit,
    onClearError: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val biometricAvailable = remember { BiometricVault.canUseBiometric(context) }
    val biometricEnrolled = remember(ui.hasIdentity) { BiometricVault.isEnrolled(context) }

    // Default tab: Unlock if identity exists locally, otherwise Sign Up.
    var selectedMode by remember(ui.hasIdentity) {
        mutableIntStateOf(if (ui.hasIdentity) 1 else 0)
    }

    var username by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var pronouns by remember { mutableStateOf("") }
    var bio by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var enrollBiometric by remember { mutableStateOf(biometricAvailable) }

    var loginPass by remember { mutableStateOf("") }
    var biometricError by remember { mutableStateOf<String?>(null) }

    var restoreKind by remember { mutableIntStateOf(0) } // 0 = 24-word phrase, 1 = LCKEY1 armored
    var recoveryInput by remember { mutableStateOf("") }
    var backupPassInput by remember { mutableStateOf("") }
    var restoreUsername by remember { mutableStateOf("") }
    var restoreDisplay by remember { mutableStateOf("") }
    var restorePin by remember { mutableStateOf("") }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Material 3 Expressive Hero Card
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                    MaterialTheme.colorScheme.surfaceContainerLow,
                                    MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f)
                                )
                            )
                        )
                        .padding(22.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(58.dp)
                                    .clip(MaterialShapes.Cookie7Sided.toShape())
                                    .background(MaterialTheme.colorScheme.primary),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Shield,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "LibreChat",
                                    style = MaterialTheme.typography.headlineLargeEmphasized,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                Text(
                                    text = "Sovereign QUIC P2P · Zero Telemetry",
                                    style = MaterialTheme.typography.labelLargeEmphasized,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f)
                        ) {
                            Text(
                                text = "Ed25519 identity · X25519 E2EE · ChaCha20-Poly1305 · iroh QUIC",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            // Connected Expressive Segmented Mode Switcher
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
            ) {
                val modes = listOf("Sign Up", "Unlock", "Restore")
                modes.forEachIndexed { idx, label ->
                    val shapes = when (idx) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        modes.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    }
                    ToggleButton(
                        checked = selectedMode == idx,
                        onCheckedChange = {
                            selectedMode = idx
                            onClearError()
                            biometricError = null
                        },
                        shapes = shapes,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            val errMsg = biometricError ?: ui.errorBanner
            if (!errMsg.isNullOrBlank()) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errMsg,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            if (ui.busyMessage != null) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        ContainedLoadingIndicator(modifier = Modifier.size(34.dp))
                        Text(
                            text = ui.busyMessage,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            AnimatedContent(targetState = selectedMode, label = "onboardingTab") { mode ->
                when (mode) {
                    0 -> {
                        Card(
                            shape = MaterialTheme.shapes.large,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = "Create Sovereign Identity",
                                    style = MaterialTheme.typography.titleLargeEmphasized
                                )
                                OutlinedTextField(
                                    value = username,
                                    onValueChange = { username = it },
                                    label = { Text("@username") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = displayName,
                                    onValueChange = { displayName = it },
                                    label = { Text("Display Name") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = pronouns,
                                        onValueChange = { pronouns = it },
                                        label = { Text("Pronouns", maxLines = 1) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = passphrase,
                                        onValueChange = { passphrase = it },
                                        label = { Text("Vault PIN", maxLines = 1) },
                                        visualTransformation = PasswordVisualTransformation(),
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                OutlinedTextField(
                                    value = bio,
                                    onValueChange = { bio = it },
                                    label = { Text("Bio (optional)") },
                                    maxLines = 3,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                if (biometricAvailable && activity != null) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Checkbox(
                                            checked = enrollBiometric,
                                            onCheckedChange = { enrollBiometric = it }
                                        )
                                        Text(
                                            text = "Bind biometric keystore unlock",
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                    }
                                }
                                Button(
                                    onClick = {
                                        onSignUp(username, displayName, passphrase, pronouns, bio)
                                    },
                                    enabled = username.isNotBlank() && passphrase.isNotBlank() && ui.busyMessage == null,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                ) {
                                    Icon(Icons.Rounded.PersonAdd, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Generate Keypair & Enter")
                                }
                            }
                        }
                    }

                    1 -> {
                        Card(
                            shape = MaterialTheme.shapes.large,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Text(
                                    text = if (ui.hasIdentity) {
                                        "Unlock @${ui.localProfile?.username ?: "vault"}"
                                    } else {
                                        "No Local Keystore Yet"
                                    },
                                    style = MaterialTheme.typography.titleLargeEmphasized
                                )
                                if (ui.hasIdentity) {
                                    OutlinedTextField(
                                        value = loginPass,
                                        onValueChange = { loginPass = it },
                                        label = { Text("Vault PIN / Passphrase") },
                                        visualTransformation = PasswordVisualTransformation(),
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Button(
                                        onClick = { onLoginUnlock(loginPass) },
                                        enabled = loginPass.isNotBlank() && ui.busyMessage == null,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(52.dp)
                                    ) {
                                        Icon(Icons.Rounded.LockOpen, contentDescription = null)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Unlock Keystore")
                                    }
                                    if (biometricAvailable && biometricEnrolled && activity != null) {
                                        FilledTonalButton(
                                            onClick = {
                                                BiometricVault.unlockWithBiometric(
                                                    activity = activity,
                                                    onDecryptedPassphrase = { decPass ->
                                                        onLoginUnlock(decPass)
                                                    },
                                                    onError = { err -> biometricError = err }
                                                )
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(50.dp)
                                        ) {
                                            Icon(Icons.Rounded.Fingerprint, contentDescription = null)
                                            Spacer(Modifier.width(8.dp))
                                            Text("Unlock with Biometrics")
                                        }
                                    }
                                } else {
                                    Text(
                                        text = "Switch to Sign Up to generate a new sovereign keypair, or Restore to import an existing 24-word phrase or LCKEY1 backup.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    else -> {
                        Card(
                            shape = MaterialTheme.shapes.large,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = "Restore Identity",
                                    style = MaterialTheme.typography.titleLargeEmphasized
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                                ) {
                                    ToggleButton(
                                        checked = restoreKind == 0,
                                        onCheckedChange = { restoreKind = 0 },
                                        shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("24-Word Phrase", maxLines = 1)
                                    }
                                    ToggleButton(
                                        checked = restoreKind == 1,
                                        onCheckedChange = { restoreKind = 1 },
                                        shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("LCKEY1 Backup", maxLines = 1)
                                    }
                                }

                                OutlinedTextField(
                                    value = recoveryInput,
                                    onValueChange = { recoveryInput = it },
                                    label = {
                                        Text(
                                            if (restoreKind == 0) "24-word recovery phrase"
                                            else "Armored backup (LCKEY1:...)"
                                        )
                                    },
                                    maxLines = 4,
                                    trailingIcon = {
                                        IconButton(onClick = {
                                            recoveryInput = readClipboardText(context).orEmpty()
                                        }) {
                                            Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste")
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )

                                if (restoreKind == 1) {
                                    OutlinedTextField(
                                        value = backupPassInput,
                                        onValueChange = { backupPassInput = it },
                                        label = { Text("Backup Export Passphrase") },
                                        visualTransformation = PasswordVisualTransformation(),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = restoreUsername,
                                        onValueChange = { restoreUsername = it },
                                        label = { Text("@username", maxLines = 1) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = restoreDisplay,
                                        onValueChange = { restoreDisplay = it },
                                        label = { Text("Display Name", maxLines = 1) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                }

                                OutlinedTextField(
                                    value = restorePin,
                                    onValueChange = { restorePin = it },
                                    label = { Text("New Local Vault PIN") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Button(
                                    onClick = {
                                        if (restoreKind == 0) {
                                            onImportPhrase(recoveryInput, restoreUsername, restoreDisplay, restorePin)
                                        } else {
                                            onImportBackup(
                                                recoveryInput,
                                                backupPassInput,
                                                restorePin,
                                                restoreUsername,
                                                restoreDisplay
                                            )
                                        }
                                    },
                                    enabled = recoveryInput.isNotBlank() &&
                                        restoreUsername.isNotBlank() &&
                                        restorePin.isNotBlank() &&
                                        (restoreKind == 0 || backupPassInput.isNotBlank()),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                ) {
                                    Icon(Icons.Rounded.Restore, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Restore & Bind Node")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // One-time recovery vault dialog shown after sign-up
    val signup = ui.signupResult
    if (signup != null) {
        RecoveryVaultDialog(
            signup = signup,
            shouldOfferBiometric = enrollBiometric && biometricAvailable && activity != null && passphrase.isNotBlank(),
            onEnrollBiometric = {
                if (activity != null) {
                    BiometricVault.enrollWithBiometric(
                        activity = activity,
                        passphrase = passphrase,
                        onSuccess = { onDismissSignupVault() },
                        onError = { err -> biometricError = err }
                    )
                }
            },
            onDismiss = onDismissSignupVault
        )
    }
}

@Composable
private fun RecoveryVaultDialog(
    signup: SignupResult,
    shouldOfferBiometric: Boolean,
    onEnrollBiometric: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Key, contentDescription = null) },
        title = { Text("Back Up Your Sovereign Keys") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Your 24-word recovery phrase is the sole master secret for @${signup.profile.username}. LibreChat never sends keys to any server.",
                    style = MaterialTheme.typography.bodySmall
                )
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    Text(
                        text = signup.recoveryPhrase,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = LibreChatPalette.MonospaceFont),
                        modifier = Modifier.padding(12.dp)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { copyToClipboard(context, "Recovery Phrase", signup.recoveryPhrase) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy Phrase")
                    }
                    OutlinedButton(
                        onClick = { copyToClipboard(context, "Encrypted Backup", signup.armoredBackup) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy LCKEY1")
                    }
                }
            }
        },
        confirmButton = {
            if (shouldOfferBiometric) {
                Button(onClick = onEnrollBiometric) {
                    Icon(Icons.Rounded.Fingerprint, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Bind Biometric & Continue")
                }
            } else {
                Button(onClick = onDismiss) {
                    Text("I Saved My Phrase")
                }
            }
        },
        dismissButton = {
            if (shouldOfferBiometric) {
                TextButton(onClick = onDismiss) {
                    Text("Skip Biometrics")
                }
            }
        }
    )
}

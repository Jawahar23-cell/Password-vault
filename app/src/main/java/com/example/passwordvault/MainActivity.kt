package com.example.passwordvault

import android.content.Context
import android.os.Bundle
import android.util.Base64
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import java.util.UUID

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Prevent screenshots, screen recording, and the app preview in Recents
        // from leaking your passwords.
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { VaultApp() }
            }
        }
    }
}

private fun toast(context: Context, msg: String) =
    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

@Composable
fun VaultApp() {
    val context = LocalContext.current
    val activity = context as FragmentActivity
    val crypto = remember { CryptoManager() }
    val store = remember { VaultStore(context) }
    val auth = remember { BiometricAuthenticator(activity) }

    var unlocked by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf(store.load()) }

    if (!unlocked) {
        UnlockScreen(
            status = auth.status(),
            onUnlock = {
                auth.authenticate(
                    title = "Unlock Password Vault",
                    subtitle = "Verify your identity to open the vault",
                    onSuccess = { unlocked = true },
                    onError = { msg -> toast(context, msg) }
                )
            }
        )
    } else {
        VaultScreen(
            entries = entries,
            onAdd = { label, secret ->
                // Encryption requires one biometric (it produces the key operation).
                val cipher = crypto.encryptCipher()
                auth.authenticate(
                    title = "Confirm to Save",
                    subtitle = "Verify to encrypt \"$label\"",
                    cryptoObject = BiometricPrompt.CryptoObject(cipher),
                    onSuccess = { co ->
                        val c = co!!.cipher!!
                        val ct = c.doFinal(secret.toByteArray(Charsets.UTF_8))
                        val entry = VaultEntry(
                            id = UUID.randomUUID().toString(),
                            label = label,
                            ivBase64 = Base64.encodeToString(c.iv, Base64.NO_WRAP),
                            cipherBase64 = Base64.encodeToString(ct, Base64.NO_WRAP)
                        )
                        entries = entries + entry
                        store.save(entries)
                    },
                    onError = { msg -> toast(context, msg) }
                )
            },
            onReveal = { entry, onPlain ->
                // ---- TWO-STEP VERIFICATION for each stored item ----
                // Step 1: a first independent biometric confirmation.
                auth.authenticate(
                    title = "Step 1 of 2",
                    subtitle = "First verification for \"${entry.label}\"",
                    onSuccess = {
                        // Step 2: a second biometric confirmation that ALSO unlocks
                        // the Keystore cipher and decrypts the secret.
                        val iv = Base64.decode(entry.ivBase64, Base64.NO_WRAP)
                        val cipher = crypto.decryptCipher(iv)
                        auth.authenticate(
                            title = "Step 2 of 2",
                            subtitle = "Second verification to reveal",
                            cryptoObject = BiometricPrompt.CryptoObject(cipher),
                            onSuccess = { co ->
                                val ct = Base64.decode(entry.cipherBase64, Base64.NO_WRAP)
                                val plain = String(co!!.cipher!!.doFinal(ct), Charsets.UTF_8)
                                onPlain(plain)
                            },
                            onError = { msg -> toast(context, msg) }
                        )
                    },
                    onError = { msg -> toast(context, msg) }
                )
            },
            onDelete = { entry ->
                entries = entries.filterNot { it.id == entry.id }
                store.save(entries)
            },
            onLock = { unlocked = false }
        )
    }
}

@Composable
private fun UnlockScreen(status: Int, onUnlock: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("\uD83D\uDD12", style = MaterialTheme.typography.displayLarge)
        Spacer(Modifier.height(16.dp))
        Text("Password Vault", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))

        val ready = status == BiometricManager.BIOMETRIC_SUCCESS
        val message = when (status) {
            BiometricManager.BIOMETRIC_SUCCESS ->
                "Locked. Authenticate with your biometric to continue."
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
                "No fingerprint or face is enrolled. Add one in Settings to use this app."
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE ->
                "This device has no biometric hardware."
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
                "Biometric hardware is currently unavailable."
            else -> "Biometric authentication is not available right now."
        }
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
        Spacer(Modifier.height(32.dp))
        Button(onClick = onUnlock, enabled = ready) { Text("Unlock") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VaultScreen(
    entries: List<VaultEntry>,
    onAdd: (label: String, secret: String) -> Unit,
    onReveal: (VaultEntry, (String) -> Unit) -> Unit,
    onDelete: (VaultEntry) -> Unit,
    onLock: () -> Unit
) {
    var showAdd by remember { mutableStateOf(false) }
    var revealLabel by remember { mutableStateOf<String?>(null) }
    var revealValue by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<VaultEntry?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("My Passwords") },
                actions = { TextButton(onClick = onLock) { Text("Lock") } }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                text = { Text("Add") },
                icon = { Text("+") },
                onClick = { showAdd = true }
            )
        }
    ) { padding ->
        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("No passwords yet. Tap Add to store one.")
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(12.dp)
            ) {
                items(entries, key = { it.id }) { entry ->
                    ElevatedCard(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Row(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                entry.label,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = {
                                onReveal(entry) { plain ->
                                    revealLabel = entry.label
                                    revealValue = plain
                                }
                            }) { Text("Reveal") }
                            TextButton(onClick = { pendingDelete = entry }) { Text("Delete") }
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        AddDialog(
            onDismiss = { showAdd = false },
            onConfirm = { label, secret ->
                showAdd = false
                onAdd(label, secret)
            }
        )
    }

    if (revealValue != null) {
        AlertDialog(
            onDismissRequest = { revealValue = null; revealLabel = null },
            title = { Text(revealLabel ?: "Password") },
            text = {
                SelectionText(revealValue!!)
            },
            confirmButton = {
                TextButton(onClick = { revealValue = null; revealLabel = null }) { Text("Close") }
            }
        )
    }

    pendingDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete entry?") },
            text = { Text("Remove \"${entry.label}\" permanently?") },
            confirmButton = {
                TextButton(onClick = { onDelete(entry); pendingDelete = null }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SelectionText(value: String) {
    androidx.compose.foundation.text.selection.SelectionContainer {
        Text(value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddDialog(
    onDismiss: () -> Unit,
    onConfirm: (label: String, secret: String) -> Unit
) {
    var label by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add password") },
        text = {
            Column {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Label (e.g. Gmail)") },
                    singleLine = true
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text("Password / secret") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = label.isNotBlank() && secret.isNotEmpty(),
                onClick = { onConfirm(label.trim(), secret) }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

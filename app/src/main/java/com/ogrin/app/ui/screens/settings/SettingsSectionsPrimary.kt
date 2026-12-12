package com.ogrin.app.ui.screens.settings

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.ogrin.app.data.model.AccountDetails
import com.ogrin.app.data.model.MfaFactor
import com.ogrin.app.data.model.UserPreferences
import com.ogrin.app.data.repository.OGrinRepository
import com.ogrin.app.ui.components.ConfirmActionDialog
import com.ogrin.app.ui.components.UserAvatar
import com.ogrin.app.ui.theme.LocalOGrinColors
import com.ogrin.app.ui.theme.ogrinOutlinedTextFieldColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ProfileSettingsContent(
    userId: String,
    repository: OGrinRepository,
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val profile by repository.observeProfile(userId).collectAsState(initial = null)
    var displayName by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var firstName by remember { mutableStateOf("") }
    var lastName by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var bio by remember { mutableStateOf("") }
    var initialized by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(userId, profile) {
        if (!initialized && profile != null) {
            displayName = profile?.displayName.orEmpty()
            username = profile?.username.orEmpty()
            val details = repository.getAccountDetails(userId)
            firstName = details.firstName
            lastName = details.lastName
            phone = details.phone
            bio = details.bio
            initialized = true
        }
    }

    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                repository.updateAvatar(userId, uri)
                    .onSuccess { onShowMessage("Photo modifiée") }
                    .onFailure { onShowMessage(it.message ?: "Envoi impossible") }
                busy = false
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
        ) {
            UserAvatar(
                name = displayName.ifBlank { profile?.displayName ?: "Moi" },
                url = profile?.avatarUrl,
                size = 96.dp,
                ownerUserId = userId,
                repository = repository
            )
            Spacer(modifier = Modifier.height(10.dp))
            TextButton(
                onClick = {
                    avatarPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                enabled = !busy,
                modifier = Modifier.testTag("profile_change_avatar_button")
            ) {
                Icon(Icons.Filled.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Modifier la photo", fontWeight = FontWeight.SemiBold)
            }
        }

        SettingsSectionCard {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(16.dp)
            ) {
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { if (it.length <= 50) displayName = it },
                    label = { Text("Nom affiché") },
                    singleLine = true,
                    colors = ogrinOutlinedTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("profile_display_name_input")
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { if (it.length <= 20) username = it },
                    label = { Text("Nom d'utilisateur") },
                    prefix = { Text("@") },
                    singleLine = true,
                    colors = ogrinOutlinedTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("profile_username_input")
                )
                OutlinedTextField(
                    value = firstName,
                    onValueChange = { if (it.length <= 50) firstName = it },
                    label = { Text("Prénom") },
                    singleLine = true,
                    colors = ogrinOutlinedTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = lastName,
                    onValueChange = { if (it.length <= 50) lastName = it },
                    label = { Text("Nom") },
                    singleLine = true,
                    colors = ogrinOutlinedTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { if (it.length <= 25) phone = it },
                    label = { Text("Téléphone") },
                    singleLine = true,
                    colors = ogrinOutlinedTextFieldColors(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = bio,
                    onValueChange = { if (it.length <= 200) bio = it },
                    label = { Text("Biographie") },
                    minLines = 2,
                    maxLines = 4,
                    colors = ogrinOutlinedTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Button(
            onClick = {
                scope.launch {
                    busy = true
                    repository.saveProfileAndDetails(
                        userId = userId,
                        displayName = displayName,
                        username = username,
                        details = AccountDetails(
                            userId = userId,
                            firstName = firstName,
                            lastName = lastName,
                            phone = phone,
                            bio = bio
                        )
                    )
                        .onSuccess { onShowMessage("Profil enregistré") }
                        .onFailure { onShowMessage(it.message ?: "Enregistrement impossible") }
                    busy = false
                }
            },
            enabled = !busy,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .testTag("profile_save_button")
        ) {
            Text(if (busy) "Enregistrement…" else "Enregistrer", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun AccountSettingsContent(
    repository: OGrinRepository,
    onShowMessage: (String) -> Unit,
    onSignedOut: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val session by repository.sessionFlow.collectAsState(initial = null)
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var confirmCreds by remember { mutableStateOf(false) }
    var deleteStep by remember { mutableIntStateOf(0) }
    var deleteConfirmText by remember { mutableStateOf("") }

    LaunchedEffect(session?.email) {
        if (email.isBlank() && !session?.email.isNullOrBlank()) {
            email = session?.email.orEmpty()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsSectionCard(title = "Identifiants") {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(16.dp)
            ) {
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Adresse e-mail") },
                    singleLine = true,
                    colors = ogrinOutlinedTextFieldColors(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Nouveau mot de passe") },
                    placeholder = { Text("8 caractères minimum (optionnel)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    colors = ogrinOutlinedTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { confirmCreds = true },
                    enabled = !busy && email.isNotBlank(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Enregistrer")
                }
            }
        }

        SettingsSectionCard {
            SettingsUnavailableRow(
                icon = Icons.Filled.MailOutline,
                label = "Désactivation temporaire",
                reason = "Suspension réversible et réactivation sécurisée à développer."
            )
        }

        SettingsSectionCard(title = "Zone sensible") {
            val isRemoteAccount = session?.isRemote == true && repository.isSupabaseConfigured
            if (isRemoteAccount) {
                SettingsUnavailableRow(
                    icon = Icons.Filled.DeleteForever,
                    label = "Supprimer mon compte",
                    reason = "La suppression définitive côté serveur nécessite un point d'entrée dédié non disponible sur ce backend."
                )
            } else {
                SettingsItemRow(
                    icon = Icons.Filled.DeleteForever,
                    label = "Supprimer mon compte local",
                    hint = "Efface uniquement les données locales de cet appareil.",
                    destructive = true
                )
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                ) {
                    when (deleteStep) {
                        0 -> {
                            Button(
                                onClick = { deleteStep = 1 },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.testTag("account_delete_start_button")
                            ) {
                                Text("Supprimer le compte")
                            }
                        }
                        1 -> {
                            Text(
                                text = "Votre profil local, vos messages locaux et vos Grins locaux seront supprimés de cet appareil.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = { deleteStep = 2 },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = MaterialTheme.colorScheme.onError
                                    )
                                ) {
                                    Text("Je comprends, continuer")
                                }
                                TextButton(onClick = { deleteStep = 0 }) {
                                    Text("Annuler")
                                }
                            }
                        }
                        else -> {
                            Text(
                                text = "Cette suppression locale est irréversible sur cet appareil.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = deleteConfirmText,
                                onValueChange = { deleteConfirmText = it },
                                label = { Text("Saisissez SUPPRIMER") },
                                singleLine = true,
                                colors = ogrinOutlinedTextFieldColors(),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth().testTag("account_delete_confirm_input")
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            repository.deleteMyAccount()
                                                .onSuccess {
                                                    onShowMessage("Compte local supprimé")
                                                    onSignedOut()
                                                }
                                                .onFailure { err ->
                                                    onShowMessage(err.message ?: "Suppression impossible. Le compte a été conservé.")
                                                }
                                            busy = false
                                        }
                                    },
                                    enabled = deleteConfirmText == "SUPPRIMER" && !busy,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = MaterialTheme.colorScheme.onError
                                    )
                                ) {
                                    Text("Confirmer la suppression définitive")
                                }
                                TextButton(onClick = {
                                    deleteStep = 0
                                    deleteConfirmText = ""
                                }) {
                                    Text("Annuler")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmCreds) {
        ConfirmActionDialog(
            title = "Modifier la connexion ?",
            message = "Confirmer la modification des informations de connexion ?",
            onConfirm = {
                confirmCreds = false
                scope.launch {
                    busy = true
                    repository.updateAccountCredentials(email, password.ifBlank { null })
                        .onSuccess { msg ->
                            password = ""
                            onShowMessage(msg)
                        }
                        .onFailure {
                            onShowMessage(it.message ?: "Modification impossible.")
                        }
                    busy = false
                }
            },
            onDismiss = { confirmCreds = false }
        )
    }
}

@Composable
fun PrivacySettingsContent(
    userId: String,
    prefs: UserPreferences,
    repository: OGrinRepository,
    onOpenSection: (String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val blocked by repository.observeBlockedProfiles(userId).collectAsState(initial = emptyList())
    var unblockTarget by remember { mutableStateOf<Pair<String, String>?>(null) }

    var totpFactors by remember { mutableStateOf<List<MfaFactor>>(emptyList()) }
    var factorsLoading by remember { mutableStateOf(true) }
    var factorsError by remember { mutableStateOf<String?>(null) }
    var factorsRetryNonce by remember { mutableIntStateOf(0) }
    var enrollment by remember { mutableStateOf<OGrinRepository.TotpEnrollment?>(null) }
    var pendingVerifyFactorId by remember { mutableStateOf<String?>(null) }
    var totpCode by remember { mutableStateOf("") }
    var totpBusy by remember { mutableStateOf(false) }

    val verifiedFactors = remember(totpFactors) { totpFactors.filter { it.isVerifiedTotp } }
    val unverifiedFactors = remember(totpFactors) { totpFactors.filter { !it.isVerifiedTotp } }

    LaunchedEffect(userId, factorsRetryNonce) {
        factorsLoading = true
        factorsError = null
        repository.fetchTotpFactors()
            .onSuccess { list -> totpFactors = list }
            .onFailure { err -> factorsError = err.message ?: "Vérification MFA indisponible" }
        factorsLoading = false
    }

    val visibilityOptions = listOf(
        "everyone" to "Tout le monde",
        "contacts" to "Mes contacts",
        "nobody" to "Personne"
    )
    val disappearOptions = listOf(
        0 to "Désactivé",
        86400 to "24 heures",
        604800 to "7 jours",
        7776000 to "90 jours"
    )

    fun savePref(transform: (UserPreferences) -> UserPreferences) {
        scope.launch {
            repository.updatePreferences(userId, transform)
                .onFailure { onShowMessage(it.message ?: "Enregistrement refusé") }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsSectionCard(title = "Visibilité") {
            SettingsChoiceRow(
                icon = Icons.Filled.Visibility,
                label = "Photo de profil",
                value = prefs.avatarVisibility,
                options = visibilityOptions,
                onChange = { v -> savePref { it.copy(avatarVisibility = v) } }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsChoiceRow(
                icon = Icons.Filled.Person,
                label = "Informations personnelles",
                value = prefs.infoVisibility,
                options = visibilityOptions,
                onChange = { v -> savePref { it.copy(infoVisibility = v) } }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsUnavailableRow(
                icon = Icons.Filled.History,
                label = "Dernière connexion",
                reason = "Non collectée actuellement : aucune dernière connexion n'est publiée."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsUnavailableRow(
                icon = Icons.Filled.Visibility,
                label = "Statut en ligne",
                reason = "Présence en ligne non publiée actuellement."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsToggleRow(
                icon = Icons.Filled.DoneAll,
                label = "Confirmations de lecture",
                checked = prefs.readReceipts,
                onCheckedChange = { v -> savePref { it.copy(readReceipts = v) } }
            )
        }

        SettingsSectionCard(title = "Messages") {
            SettingsChoiceRow(
                icon = Icons.Filled.Timer,
                label = "Durée par défaut de mes nouveaux messages",
                value = prefs.disappear,
                options = disappearOptions,
                onChange = { v -> savePref { it.copy(disappear = v) } }
            )
            Text(
                text = "Le minuteur de la discussion est prioritaire. Les messages expirés sont masqués, pas encore effacés automatiquement du stockage.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
            )
        }

        SettingsSectionCard(title = "Utilisateurs bloqués") {
            if (blocked.isEmpty()) {
                Text(
                    text = "Aucun utilisateur bloqué",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            } else {
                blocked.forEachIndexed { idx, user ->
                    if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                    SettingsItemRow(
                        icon = Icons.Filled.Block,
                        label = user.displayName,
                        hint = "@${user.username}",
                        trailing = {
                            OutlinedButton(
                                onClick = { unblockTarget = user.id to user.displayName },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Débloquer")
                            }
                        }
                    )
                }
            }
        }

        SettingsSectionCard(title = "Sécurité") {
            val activeVerifyFactorId = enrollment?.factorId ?: pendingVerifyFactorId
            val mfaHint = when {
                factorsLoading -> "Vérification en cours…"
                factorsError != null -> factorsError
                verifiedFactors.isNotEmpty() -> "Activée et vérifiée"
                unverifiedFactors.isNotEmpty() -> "Facteur créé mais non vérifié"
                else -> "Protection TOTP non configurée"
            }
            SettingsItemRow(
                icon = Icons.Filled.Key,
                label = "Vérification en deux étapes",
                hint = mfaHint,
                trailing = {
                    when {
                        factorsLoading -> CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                        factorsError != null -> TextButton(onClick = { factorsRetryNonce++ }) {
                            Text("Réessayer")
                        }
                        verifiedFactors.isNotEmpty() -> Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = "Activée",
                            tint = LocalOGrinColors.current.success
                        )
                        unverifiedFactors.isNotEmpty() -> Button(
                            onClick = {
                                pendingVerifyFactorId = unverifiedFactors.first().id
                                totpCode = ""
                            },
                            enabled = !totpBusy && activeVerifyFactorId == null,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Finaliser")
                        }
                        else -> Button(
                            onClick = {
                                scope.launch {
                                    totpBusy = true
                                    repository.enrollTotpFactor()
                                        .onSuccess {
                                            enrollment = it
                                            pendingVerifyFactorId = it.factorId
                                            totpCode = ""
                                        }
                                        .onFailure { onShowMessage(it.message ?: "Configuration impossible") }
                                    totpBusy = false
                                }
                            },
                            enabled = !totpBusy && activeVerifyFactorId == null,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Configurer")
                        }
                    }
                }
            )
            if (activeVerifyFactorId != null) {
                val pendingEnroll = enrollment
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                ) {
                    Text(
                        text = if (pendingEnroll != null) {
                            "Ajoutez cette clé à votre application d'authentification, puis saisissez le code à six chiffres."
                        } else {
                            "Saisissez le code à six chiffres de votre application d'authentification pour activer ce facteur."
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (pendingEnroll != null && pendingEnroll.secret.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = pendingEnroll.secret,
                                fontWeight = FontWeight.Medium,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                    OutlinedTextField(
                        value = totpCode,
                        onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) totpCode = it },
                        label = { Text("Code à 6 chiffres") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        colors = ogrinOutlinedTextFieldColors(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                totpBusy = true
                                repository.verifyTotpFactor(activeVerifyFactorId, totpCode)
                                    .onSuccess {
                                        enrollment = null
                                        pendingVerifyFactorId = null
                                        totpCode = ""
                                        factorsRetryNonce++
                                        onShowMessage("Vérification en deux étapes activée")
                                    }
                                    .onFailure { onShowMessage(it.message ?: "Code invalide ou expiré") }
                                totpBusy = false
                            }
                        },
                        enabled = !totpBusy && totpCode.length == 6
                    ) {
                        Text("Vérifier")
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsUnavailableRow(
                icon = Icons.Filled.Smartphone,
                label = "Appareils connectés et sessions actives",
                reason = "Inventaire des appareils et révocation individuelle à développer."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsUnavailableRow(
                icon = Icons.Filled.Lock,
                label = "Verrouillage PIN ou biométrique",
                reason = "Stockage sécurisé local et authentification biométrique à intégrer."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsItemRow(
                icon = Icons.Filled.Smartphone,
                label = "Déconnexion à distance",
                onClick = { onOpenSection("logout") },
                trailing = {
                    TextButton(onClick = { onOpenSection("logout") }) {
                        Text("Tous les appareils")
                    }
                }
            )
        }
    }

    unblockTarget?.let { (targetId, targetName) ->
        ConfirmActionDialog(
            title = "Débloquer $targetName ?",
            message = "Débloquer cet utilisateur ?",
            confirmLabel = "Débloquer",
            onConfirm = {
                unblockTarget = null
                scope.launch {
                    repository.toggleBlock(userId, targetId, false)
                        .onSuccess { onShowMessage("Utilisateur débloqué") }
                        .onFailure { onShowMessage(it.message ?: "Déblocage refusé") }
                }
            },
            onDismiss = { unblockTarget = null }
        )
    }
}

@Composable
fun NotificationsSettingsContent(
    userId: String,
    prefs: UserPreferences,
    repository: OGrinRepository,
    onOpenSection: (String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    var permissionGranted by remember { mutableStateOf(hasNotificationPermission()) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionGranted = granted
        if (granted) {
            scope.launch {
                repository.updatePreferences(userId) { it.copy(notifications = true) }
                    .onSuccess { onShowMessage("Notifications activées sur cet appareil") }
                    .onFailure { onShowMessage(it.message ?: "Enregistrement refusé") }
            }
        } else {
            onShowMessage("Autorisez les notifications dans les paramètres Android")
        }
    }

    fun playPreviewRingtone(tone: String) {
        scope.launch(Dispatchers.Default) {
            runCatching {
                val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
                when (tone) {
                    "bright" -> {
                        tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 160)
                        delay(200)
                    }
                    "bell" -> {
                        tg.startTone(ToneGenerator.TONE_SUP_CONFIRM, 220)
                        delay(260)
                    }
                    else -> {
                        tg.startTone(ToneGenerator.TONE_PROP_BEEP, 140)
                        delay(180)
                    }
                }
                tg.release()
            }
        }
    }

    fun triggerVibration(): Boolean {
        return runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(VibratorManager::class.java)
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            }
            if (vibrator == null || !vibrator.hasVibrator()) return false
            vibrator.vibrate(VibrationEffect.createOneShot(150L, VibrationEffect.DEFAULT_AMPLITUDE))
            true
        }.getOrDefault(false)
    }

    fun saveNotifPref(transform: (UserPreferences) -> UserPreferences) {
        scope.launch {
            repository.updatePreferences(userId, transform)
                .onFailure { onShowMessage(it.message ?: "Enregistrement refusé") }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsSectionCard {
            SettingsToggleRow(
                icon = Icons.Filled.Notifications,
                label = "Notifications des messages",
                hint = if (permissionGranted) "Autorisées sur cet appareil" else "Autorisation système requise",
                checked = prefs.notifications && permissionGranted,
                onCheckedChange = { enable ->
                    if (enable && !permissionGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        saveNotifPref { it.copy(notifications = enable) }
                    }
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsToggleRow(
                icon = Icons.AutoMirrored.Filled.VolumeUp,
                label = "Sons de notification",
                checked = prefs.sound,
                onCheckedChange = { v -> saveNotifPref { it.copy(sound = v) } }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsChoiceRow(
                icon = Icons.Filled.MusicNote,
                label = "Sonnerie",
                value = prefs.ringtone,
                options = listOf("soft" to "Douce", "bright" to "Claire", "bell" to "Cloche"),
                onChange = { v ->
                    playPreviewRingtone(v)
                    saveNotifPref { it.copy(ringtone = v) }
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsToggleRow(
                icon = Icons.Filled.Vibration,
                label = "Vibrations",
                checked = prefs.vibration,
                onCheckedChange = { v ->
                    if (v && !triggerVibration()) {
                        onShowMessage("Vibrations non prises en charge sur cet appareil")
                    }
                    saveNotifPref { it.copy(vibration = v) }
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsToggleRow(
                icon = Icons.Filled.Visibility,
                label = "Aperçu des messages",
                checked = prefs.previews,
                onCheckedChange = { v -> saveNotifPref { it.copy(previews = v) } }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsToggleRow(
                icon = Icons.Filled.DarkMode,
                label = "Ne pas déranger",
                checked = prefs.dnd,
                onCheckedChange = { v -> saveNotifPref { it.copy(dnd = v) } }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsUnavailableRow(
                icon = Icons.Filled.ChatBubble,
                label = "Notifications des groupes",
                reason = "Les discussions de groupe ne sont pas encore disponibles."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsUnavailableRow(
                icon = Icons.Filled.Phone,
                label = "Notifications des appels audio",
                reason = "Service d'appels non connecté."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsUnavailableRow(
                icon = Icons.Filled.Videocam,
                label = "Notifications des appels vidéo",
                reason = "Service d'appels non connecté."
            )
        }

        OutlinedButton(
            onClick = { onOpenSection("storage") },
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().height(48.dp)
        ) {
            Text("Notifications par conversation")
        }

        SettingsSectionCard(title = "Push en arrière-plan") {
            SettingsUnavailableRow(
                icon = Icons.Filled.NotificationsActive,
                label = "Notifications lorsque l'application est fermée",
                reason = "Les alertes en direct sont actives dans l'application ; le service push natif (OneSignal / FCM) reste à connecter côté serveur."
            )
        }
    }
}

@Composable
fun AppearanceSettingsContent(
    userId: String,
    prefs: UserPreferences,
    repository: OGrinRepository,
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val extraColors = LocalOGrinColors.current
    val primaryDotColor = MaterialTheme.colorScheme.primary
    val surfaceVariantColor = MaterialTheme.colorScheme.surfaceVariant
    fun saveAppearancePref(transform: (UserPreferences) -> UserPreferences) {
        scope.launch {
            repository.updatePreferences(userId, transform)
                .onFailure { onShowMessage(it.message ?: "Enregistrement refusé") }
        }
    }
    val previewModifier = when (prefs.wallpaper) {
        "peach" -> Modifier.background(
            Brush.verticalGradient(
                listOf(
                    extraColors.primaryGlow.copy(alpha = 0.22f),
                    surfaceVariantColor.copy(alpha = 0.65f)
                )
            )
        )
        "dots" -> Modifier
            .background(surfaceVariantColor.copy(alpha = 0.55f))
            .drawBehind {
                val step = 20.dp.toPx()
                val radius = 1.6.dp.toPx()
                var x = step / 2f
                while (x < size.width) {
                    var y = step / 2f
                    while (y < size.height) {
                        drawCircle(
                            color = primaryDotColor.copy(alpha = 0.16f),
                            radius = radius,
                            center = Offset(x, y)
                        )
                        y += step
                    }
                    x += step
                }
            }
        else -> Modifier.background(surfaceVariantColor.copy(alpha = 0.55f))
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsSectionCard(title = "Votre thème") {
            SettingsChoiceRow(
                icon = Icons.Filled.LightMode,
                label = "Mode",
                value = prefs.theme,
                options = listOf("light" to "Clair", "dark" to "Sombre", "system" to "Automatique"),
                onChange = { v -> saveAppearancePref { it.copy(theme = v) } }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsChoiceRow(
                icon = Icons.Filled.Palette,
                label = "Couleur d'accent",
                value = prefs.accent,
                options = listOf("orange" to "Orange", "rose" to "Rose", "green" to "Vert"),
                onChange = { v -> saveAppearancePref { it.copy(accent = v) } }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsChoiceRow(
                icon = Icons.Filled.ChatBubbleOutline,
                label = "Espacement des messages",
                value = prefs.bubble,
                options = listOf("soft" to "Aéré", "compact" to "Compact"),
                onChange = { v -> saveAppearancePref { it.copy(bubble = v) } }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsChoiceRow(
                icon = Icons.Filled.Image,
                label = "Fond des discussions",
                value = prefs.wallpaper,
                options = listOf("plain" to "Uni", "peach" to "Pêche", "dots" to "Points"),
                onChange = { v -> saveAppearancePref { it.copy(wallpaper = v) } }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsChoiceRow(
                icon = Icons.Filled.FormatSize,
                label = "Taille du texte",
                value = prefs.textSize,
                options = listOf("small" to "Petite", "normal" to "Normale", "large" to "Grande"),
                onChange = { v -> saveAppearancePref { it.copy(textSize = v) } }
            )
        }

        Column {
            Text(
                text = "APERÇU",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
            )
            Surface(
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                val gap = if (prefs.bubble == "compact") 6.dp else 12.dp
                Column(
                    verticalArrangement = Arrangement.spacedBy(gap),
                    modifier = previewModifier.padding(18.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .widthIn(max = 260.dp)
                            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 6.dp))
                            .background(extraColors.bubbleIn)
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = "On se retrouve sur O'Grin ?",
                            color = extraColors.bubbleInForeground,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.End)
                            .widthIn(max = 260.dp)
                            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 6.dp))
                            .background(extraColors.bubbleOut)
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = "Avec plaisir ! ☀️",
                            color = extraColors.bubbleOutForeground,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }
    }
}

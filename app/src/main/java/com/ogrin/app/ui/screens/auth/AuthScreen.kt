package com.ogrin.app.ui.screens.auth

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ogrin.app.R
import com.ogrin.app.data.repository.OGrinRepository
import com.ogrin.app.ui.theme.BrandBlack
import com.ogrin.app.ui.theme.BrandIvory
import com.ogrin.app.ui.theme.BrandOrange
import com.ogrin.app.ui.theme.BrandOrangeGlow
import com.ogrin.app.ui.theme.BrandSuccess
import com.ogrin.app.ui.theme.ogrinLightCardTextFieldColors
import kotlinx.coroutines.launch
import java.util.Calendar

private enum class AuthMode { SIGN_IN, SIGN_UP, FORGOT }

@Composable
fun AuthScreen(
    repository: OGrinRepository,
    onShowMessage: (String) -> Unit,
    onAuthenticated: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var mode by rememberSaveable { mutableStateOf(AuthMode.SIGN_IN) }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var sentNotice by remember { mutableStateOf<String?>(null) }

    fun changeMode(next: AuthMode) {
        mode = next
        sentNotice = null
        showPassword = false
    }

    fun submit() {
        if (busy) return
        scope.launch {
            busy = true
            when (mode) {
                AuthMode.SIGN_IN -> {
                    val res = repository.signIn(email, password)
                    res.onSuccess { onAuthenticated() }
                        .onFailure { onShowMessage(it.message ?: "Connexion impossible") }
                }
                AuthMode.SIGN_UP -> {
                    val res = repository.signUp(email, password, username)
                    res.onSuccess { msg ->
                        if (repository.sessionStore.getSession() != null) {
                            onShowMessage(msg)
                            onAuthenticated()
                        } else {
                            sentNotice = msg
                        }
                    }.onFailure { onShowMessage(it.message ?: "Inscription impossible") }
                }
                AuthMode.FORGOT -> {
                    val res = repository.resetPassword(email)
                    res.onSuccess { msg -> sentNotice = msg }
                        .onFailure { onShowMessage(it.message ?: "Envoi impossible") }
                }
            }
            busy = false
        }
    }

    val title = when (mode) {
        AuthMode.SIGN_IN -> "Content de vous revoir !"
        AuthMode.SIGN_UP -> "Rejoignez O'Grin"
        AuthMode.FORGOT -> "Mot de passe oublié ?"
    }
    val subtitle = when (mode) {
        AuthMode.SIGN_IN -> "Connectez-vous à votre compte."
        AuthMode.SIGN_UP -> "Créez votre compte gratuitement."
        AuthMode.FORGOT -> "Recevez un lien de réinitialisation."
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFFFFF5E8), BrandIvory, Color(0xFFFFF0DF))
                )
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            Image(
                painter = painterResource(id = R.drawable.logo_ogrin),
                contentDescription = "O'Grin",
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(76.dp)
            )

            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 24.dp)
                    .width(48.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Brush.horizontalGradient(listOf(BrandOrangeGlow, BrandOrange)))
            )

            Surface(
                shape = RoundedCornerShape(30.dp),
                color = Color.White.copy(alpha = 0.96f),
                contentColor = BrandBlack,
                shadowElevation = 10.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 440.dp)
            ) {
                CompositionLocalProvider(LocalContentColor provides BrandBlack) {
                    val authFieldColors = ogrinLightCardTextFieldColors()
                    Column(modifier = Modifier.padding(24.dp)) {
                    if (sentNotice != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color(0xFFFFF3E6)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.MarkEmailRead,
                                    contentDescription = "E-mail envoyé",
                                    tint = BrandOrange,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = "E-mail envoyé !",
                                style = MaterialTheme.typography.titleLarge,
                                color = Color(0xFF282338)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = sentNotice.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFF7B7482),
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(24.dp))
                            OutlinedButton(
                                onClick = { changeMode(AuthMode.SIGN_IN) },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                            ) {
                                Text("Retour à la connexion", color = BrandOrange, fontWeight = FontWeight.Bold)
                            }
                        }
                    } else {
                        if (mode != AuthMode.FORGOT) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color(0xFFF5F1ED))
                                    .padding(6.dp)
                            ) {
                                AuthTabButton(
                                    label = "Connexion",
                                    icon = Icons.Filled.MailOutline,
                                    selected = mode == AuthMode.SIGN_IN,
                                    onClick = { changeMode(AuthMode.SIGN_IN) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("auth_tab_signin")
                                )
                                AuthTabButton(
                                    label = "Inscription",
                                    icon = Icons.Filled.PersonAdd,
                                    selected = mode == AuthMode.SIGN_UP,
                                    onClick = { changeMode(AuthMode.SIGN_UP) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("auth_tab_signup")
                                )
                            }
                            Spacer(modifier = Modifier.height(22.dp))
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { changeMode(AuthMode.SIGN_IN) }
                                    .padding(vertical = 6.dp, horizontal = 4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Retour",
                                    tint = BrandOrange,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Retour",
                                    color = BrandOrange,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                        }

                        Text(
                            text = title,
                            style = MaterialTheme.typography.headlineMedium,
                            color = Color(0xFF282338)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF8C8591)
                        )
                        Spacer(modifier = Modifier.height(20.dp))

                        AnimatedVisibility(visible = mode == AuthMode.SIGN_UP) {
                            Column {
                                OutlinedTextField(
                                    value = username,
                                    onValueChange = { username = it },
                                    label = { Text("Nom d'utilisateur") },
                                    leadingIcon = { Icon(Icons.Filled.AlternateEmail, contentDescription = null) },
                                    singleLine = true,
                                    colors = authFieldColors,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("auth_username_input")
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                            }
                        }

                        OutlinedTextField(
                            value = email,
                            onValueChange = { email = it },
                            label = { Text("Adresse e-mail") },
                            leadingIcon = { Icon(Icons.Filled.MailOutline, contentDescription = null) },
                            singleLine = true,
                            colors = authFieldColors,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Email,
                                imeAction = if (mode == AuthMode.FORGOT) ImeAction.Done else ImeAction.Next
                            ),
                            keyboardActions = KeyboardActions(onDone = { if (mode == AuthMode.FORGOT) submit() }),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("auth_email_input")
                        )

                        if (mode != AuthMode.FORGOT) {
                            Spacer(modifier = Modifier.height(12.dp))
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text("Mot de passe") },
                                leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                                trailingIcon = {
                                    IconButton(onClick = { showPassword = !showPassword }) {
                                        Icon(
                                            imageVector = if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                            contentDescription = if (showPassword) "Masquer" else "Afficher"
                                        )
                                    }
                                },
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                singleLine = true,
                                colors = authFieldColors,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(onDone = { submit() }),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("auth_password_input")
                            )
                        }

                        if (mode == AuthMode.SIGN_IN) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                TextButton(onClick = { changeMode(AuthMode.FORGOT) }) {
                                    Text(
                                        text = "Mot de passe oublié ?",
                                        color = BrandOrange,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        } else {
                            Spacer(modifier = Modifier.height(16.dp))
                        }

                        Button(
                            onClick = { submit() },
                            enabled = !busy,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = BrandOrange),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("auth_submit_button")
                        ) {
                            if (busy) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(22.dp)
                                )
                            } else {
                                Text(
                                    text = when (mode) {
                                        AuthMode.SIGN_IN -> "Se connecter"
                                        AuthMode.SIGN_UP -> "Créer mon compte"
                                        AuthMode.FORGOT -> "Envoyer le lien"
                                    },
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        }

                        if (mode != AuthMode.FORGOT) {
                            Spacer(modifier = Modifier.height(14.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (mode == AuthMode.SIGN_IN) "Nouveau sur O'Grin ? " else "Déjà inscrit ? ",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF7B7482)
                                )
                                Text(
                                    text = if (mode == AuthMode.SIGN_IN) "Créer un compte" else "Se connecter",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = BrandOrange,
                                    modifier = Modifier.clickable {
                                        changeMode(if (mode == AuthMode.SIGN_IN) AuthMode.SIGN_UP else AuthMode.SIGN_IN)
                                    }
                                )
                            }
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(top = 22.dp, bottom = 14.dp),
                        color = Color(0xFFF2EEE9)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VerifiedUser,
                            contentDescription = "Connexion sécurisée",
                            tint = BrandSuccess,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Connexion sécurisée",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF7B7482),
                            fontWeight = FontWeight.Medium
                        )
                    }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = "© ${Calendar.getInstance().get(Calendar.YEAR)} O'Grin. Tous droits réservés.",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF9E9494)
            )
        }
    }
}

@Composable
private fun AuthTabButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgBrush = if (selected) {
        Brush.horizontalGradient(listOf(BrandOrangeGlow, BrandOrange))
    } else null

    Box(
        modifier = modifier
            .height(46.dp)
            .clip(RoundedCornerShape(13.dp))
            .then(if (bgBrush != null) Modifier.background(bgBrush) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) Color.White else Color(0xFF777080),
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                color = if (selected) Color.White else Color(0xFF777080),
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )
        }
    }
}

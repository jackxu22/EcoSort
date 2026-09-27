package com.ecosort.app.ui.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.clip
import com.ecosort.app.ui.common.SproutMark
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecosort.app.R
import com.ecosort.app.ui.theme.Spacing

/**
 * Email/password sign-in with Google and guest alternatives.
 *
 * The screen is *soft-gated*: it is reachable from the Impact header but never
 * blocks the Scan tab. A user who dismisses it without signing in keeps the
 * guest identity the ledger already resolved, and nothing is lost.
 *
 * Existing guests stay here so they can link a permanent account. The screen
 * closes after an explicit successful sign-in (including Continue as Guest),
 * or when a permanent account is already signed in.
 */
@Composable
fun LoginScreen(
    onNavigateToRegister: () -> Unit,
    onAuthSuccess: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AuthViewModel = viewModel(factory = AuthViewModel.Factory),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(uiState.shouldCloseAuthScreen) {
        if (uiState.shouldCloseAuthScreen) onAuthSuccess()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AuthBrandHeader(
            title = stringResource(R.string.auth_login_title),
            subtitle = stringResource(R.string.auth_login_subtitle),
        )

        Spacer(Modifier.height(Spacing.xl))

        // Google first: one tap, no password to invent -- the quickest way to
        // a backed-up account, so it leads.
        GoogleSignInButton(
            onClick = { viewModel.signInWithGoogle(context) },
            enabled = !uiState.isLoading,
            modifier = Modifier.fillMaxWidth(),
        )

        OrDivider(modifier = Modifier.padding(vertical = Spacing.lg))

        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text(stringResource(R.string.auth_email_label)) },
            singleLine = true,
            enabled = !uiState.isLoading,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text(stringResource(R.string.auth_password_label)) },
            singleLine = true,
            enabled = !uiState.isLoading,
            visualTransformation = if (passwordVisible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            trailingIcon = {
                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                    Icon(
                        imageVector = if (passwordVisible) {
                            Icons.Filled.VisibilityOff
                        } else {
                            Icons.Filled.Visibility
                        },
                        contentDescription = null,
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )

        uiState.errorMessageRes?.let { messageRes ->
            Spacer(Modifier.height(12.dp))
            ErrorBanner(messageRes = messageRes)
        }

        Spacer(Modifier.height(24.dp))

        Button(
            onClick = { viewModel.signInWithEmail(email, password) },
            enabled = !uiState.isLoading,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
        ) {
            if (uiState.isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                Text(stringResource(R.string.auth_login_button))
            }
        }

        Spacer(Modifier.height(Spacing.md))

        TextButton(onClick = onNavigateToRegister, enabled = !uiState.isLoading) {
            Text(stringResource(R.string.auth_switch_to_register))
        }

        // Last and quietest: the user came here from a guest profile, and
        // staying a guest is the choice they already have.
        TextButton(onClick = { viewModel.signInAnonymously() }, enabled = !uiState.isLoading) {
            Text(
                text = stringResource(R.string.auth_guest_button),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

    }
}

/**
 * Error banner rendered in the Material 3 error container palette.
 *
 * A [Card] rather than a bare [Text] so the error reads as a distinct region
 * on screen and does not get lost between the text fields and the buttons.
 */
@Composable
internal fun ErrorBanner(@androidx.annotation.StringRes messageRes: Int, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Text(
            text = stringResource(messageRes),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(Spacing.md),
        )
    }
}

/**
 * "Continue with Google" button following Google's sign-in branding:
 * a white/neutral surface, a thin border, and the multi-coloured "G" mark.
 *
 * The "G" is rendered as styled text rather than a bitmap so the button
 * scales with the system font size and needs no additional drawable
 * resources. The four Google brand colours are applied per character
 * segment to approximate the official mark within the constraints of a
 * text-only rendering.
 */
@Composable
internal fun GoogleSignInButton(
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(50.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "G",
                style = MaterialTheme.typography.titleMedium,
                color = GoogleBlue,
            )
            Text(stringResource(R.string.auth_google_button))
        }
    }
}

/** Google brand blue (#4285F4), used for the "G" mark on the sign-in button. */
private val GoogleBlue = androidx.compose.ui.graphics.Color(0xFF4285F4)

/**
 * The brand at the top of both auth screens: the sprout mark, the name, and
 * what signing in is for. The screens used to open on a bare green title.
 */
@Composable
internal fun AuthBrandHeader(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Box(
            modifier = Modifier
                .size(80.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            SproutMark(size = 48.dp, color = MaterialTheme.colorScheme.primary)
        }
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** A rule with "or" in it, between the one-tap option and the form. */
@Composable
internal fun OrDivider(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        HorizontalDivider(modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
        Text(
            text = stringResource(R.string.auth_or),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
    }
}

package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.db.OwnerEntity
import com.example.ui.theme.SardenaTheme

@Composable
fun OnboardingScreen(
    onInitialize: (ownerName: String, companyName: String, industry: String, passcode: String) -> Unit
) {
    var ownerName by remember { mutableStateOf("") }
    var companyName by remember { mutableStateOf("") }
    var industry by remember { mutableStateOf("General Enterprise") }
    var passcode by remember { mutableStateOf("") }
    var confirmPasscode by remember { mutableStateOf("") }
    var showPin by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(MaterialTheme.colorScheme.background, Color(0xFF161029), MaterialTheme.colorScheme.background)
                )
            )
            .safeDrawingPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 540.dp)
                .align(Alignment.Center)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                painter = painterResource(R.drawable.ic_sardena_mark),
                contentDescription = "Sardena OPS emblem",
                modifier = Modifier
                    .size(84.dp)
                    .clip(RoundedCornerShape(22.dp)),
                contentScale = ContentScale.Crop
            )
            Text(
                "Sardena OPS",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                "Your Company. Your AI Workforce. Your Operations.",
                style = MaterialTheme.typography.bodyMedium,
                color = SardenaTheme.extended.gold
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Owner Initialization", style = MaterialTheme.typography.titleLarge)
                    }
                    Text(
                        "Private, local-first setup. All departments, employees, deliverables, and encrypted backups remain on your device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedTextField(
                        value = ownerName,
                        onValueChange = { ownerName = it },
                        label = { Text("Owner Name") },
                        placeholder = { Text("e.g., Karim Mansour") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("onboarding_owner_name")
                    )
                    OutlinedTextField(
                        value = companyName,
                        onValueChange = { companyName = it },
                        label = { Text("Company Name") },
                        placeholder = { Text("e.g., Sardena Holdings") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("onboarding_company_name")
                    )
                    OutlinedTextField(
                        value = industry,
                        onValueChange = { industry = it },
                        label = { Text("Primary Industry / Scope") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("onboarding_industry")
                    )
                    OutlinedTextField(
                        value = passcode,
                        onValueChange = { passcode = it },
                        label = { Text("Owner Passcode (min 4 chars)") },
                        singleLine = true,
                        visualTransformation = if (showPin) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { showPin = !showPin }) {
                                Icon(
                                    if (showPin) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = "Toggle passcode visibility"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("onboarding_passcode")
                    )
                    OutlinedTextField(
                        value = confirmPasscode,
                        onValueChange = { confirmPasscode = it },
                        label = { Text("Confirm Passcode") },
                        singleLine = true,
                        visualTransformation = if (showPin) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth().testTag("onboarding_confirm_passcode")
                    )

                    if (errorText != null) {
                        Text(errorText!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }

                    Button(
                        onClick = {
                            when {
                                ownerName.isBlank() || companyName.isBlank() -> errorText = "Enter your name and company name."
                                passcode.length < 4 -> errorText = "Use at least 4 characters for your passcode."
                                passcode != confirmPasscode -> errorText = "Passcodes do not match."
                                else -> {
                                    errorText = null
                                    onInitialize(ownerName, companyName, industry, passcode)
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(52.dp).testTag("onboarding_submit_button"),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text("Initialize Headquarters", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
fun LockScreen(
    owner: OwnerEntity,
    onUnlock: (passcode: String, onResult: (Boolean) -> Unit) -> Unit
) {
    var passcode by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var showPin by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(MaterialTheme.colorScheme.background, Color(0xFF150F27), MaterialTheme.colorScheme.background)
                )
            )
            .safeDrawingPadding()
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .align(Alignment.Center)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Image(
                painter = painterResource(R.drawable.ic_sardena_mark),
                contentDescription = "Sardena OPS emblem",
                modifier = Modifier.size(76.dp).clip(RoundedCornerShape(20.dp)),
                contentScale = ContentScale.Crop
            )
            Text("Sardena OPS", style = MaterialTheme.typography.headlineLarge)
            Text("Welcome back, ${owner.displayName}", style = MaterialTheme.typography.bodyMedium, color = SardenaTheme.extended.gold)

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Session Locked", style = MaterialTheme.typography.titleMedium)
                    }
                    OutlinedTextField(
                        value = passcode,
                        onValueChange = { passcode = it; error = null },
                        label = { Text("Owner Passcode") },
                        singleLine = true,
                        visualTransformation = if (showPin) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { showPin = !showPin }) {
                                Icon(
                                    if (showPin) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = "Toggle passcode"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("unlock_passcode_input")
                    )
                    if (error != null) {
                        Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Button(
                        onClick = {
                            onUnlock(passcode) { ok ->
                                if (!ok) error = "Incorrect owner passcode."
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(50.dp).testTag("unlock_button"),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text("Unlock Headquarters")
                    }
                }
            }
        }
    }
}

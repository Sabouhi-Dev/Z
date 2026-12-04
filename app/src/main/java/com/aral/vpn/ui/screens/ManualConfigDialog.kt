package com.aral.vpn.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aral.vpn.R
import com.aral.vpn.core.ProxyProfile
import java.util.UUID

/**
 * Manual single-config builder. Covers the fields that matter for the
 * protocols the Xray core supports; transport/TLS details stay optional.
 */
@Composable
fun ManualConfigDialog(
    onDismiss: () -> Unit,
    onConfirm: (ProxyProfile) -> Unit
) {
    var protocol by remember { mutableStateOf("vless") }
    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("443") }
    var credential by remember { mutableStateOf("") }
    var security by remember { mutableStateOf("") }
    var network by remember { mutableStateOf("tcp") }
    var tls by remember { mutableStateOf("none") }
    var sni by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    val protocols = listOf("vless", "vmess", "trojan", "ss", "socks", "http")
    val networks = listOf("tcp", "ws", "grpc", "httpupgrade", "h2")
    val tlsModes = listOf("none", "tls")
    val credentialLabel = when (protocol) {
        "vless", "vmess" -> "UUID"
        "trojan", "ss" -> "رمز / Password"
        else -> "نام کاربری / رمز"
    }
    val invalidAddressPort = stringResource(R.string.invalid_address_port)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_manual)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SelectorField(
                    label = stringResource(R.string.protocol_label),
                    value = protocol,
                    options = protocols,
                    onSelect = { protocol = it }
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.config_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text(stringResource(R.string.config_address)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter { c -> c.isDigit() }.take(5) },
                    label = { Text(stringResource(R.string.config_port)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = credential,
                    onValueChange = { credential = it },
                    label = { Text(credentialLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = security,
                    onValueChange = { security = it },
                    label = { Text(stringResource(R.string.config_security)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                SelectorField(
                    label = stringResource(R.string.config_network),
                    value = network,
                    options = networks,
                    onSelect = { network = it }
                )
                SelectorField(
                    label = stringResource(R.string.config_tls),
                    value = tls,
                    options = tlsModes,
                    onSelect = { tls = it }
                )
                OutlinedTextField(
                    value = sni,
                    onValueChange = { sni = it },
                    label = { Text(stringResource(R.string.config_sni)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text(stringResource(R.string.config_host)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = path,
                    onValueChange = { path = it },
                    label = { Text(stringResource(R.string.config_path)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let {
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val portNumber = port.toIntOrNull()
                    if (address.isBlank() || portNumber == null || portNumber !in 1..65535) {
                        error = invalidAddressPort
                        return@TextButton
                    }
                    onConfirm(
                        ProxyProfile(
                            id = UUID.randomUUID().toString().replace("-", ""),
                            name = name.trim().ifEmpty { "$protocol-${address.trim()}" },
                            protocol = protocol,
                            address = address.trim(),
                            port = portNumber,
                            uuid = if (protocol in listOf("vless", "vmess", "socks", "http")) {
                                credential.trim()
                            } else "",
                            password = if (protocol in listOf("trojan", "ss", "socks", "http")) {
                                credential.trim()
                            } else "",
                            security = security.trim().ifEmpty {
                                when (protocol) {
                                    "vmess" -> "auto"
                                    "vless" -> "none"
                                    "ss" -> "aes-256-gcm"
                                    else -> ""
                                }
                            },
                            network = network,
                            tls = tls,
                            sni = sni.trim(),
                            host = host.trim(),
                            path = path.trim(),
                            source = "manual",
                            groupName = ""
                        )
                    )
                }
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
private fun SelectorField(
    label: String,
    value: String,
    options: List<String>,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "$label: $value",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium
            )
            Text("▾", style = MaterialTheme.typography.bodyMedium)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    }
                )
            }
        }
    }
}

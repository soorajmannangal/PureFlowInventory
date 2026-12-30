package com.pureflow.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pureflow.app.R
import com.pureflow.core.*

/** What customers see on invoices. */
@Composable
fun ShopScreen(s: Session, back: () -> Unit) {
    if (!s.can(Action.MANAGE_SHOP)) return Page("Shop details", back) { padding -> PageColumn(padding) { Hint("Only owners can change this.") } }
    val opId = remember { newId() }
    var shop by remember { mutableStateOf(s.db.shop) }
    var rate by remember { mutableStateOf(if (shop.gstRate == 0) "" else typed(shop.gstRate.toLong())) }
    val gst = if (rate.isBlank()) 0 else paise(rate)?.takeIf { it <= 10_000 }?.toInt()
    val pick = rememberPicturePicker("Shop logo", PictureSize.LOGO) { shop = shop.copy(logo = it) }
    val missing = if (shop.name.isBlank()) "Enter the shop name" else if (gst == null) "Check the GST rate" else null
    Page("Shop details", back, "Printed on every invoice", bottom = {
        SaveButton("Save", s, missing) { s.save(SaveShop(opId, s.user.username, nowIso(), shop.copy(gstRate = gst!!)), back) }
    }) { padding ->
        PageColumn(padding) {
            Panel("Shop") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val logo = rememberPicture(shop.logo)
                    if (logo != null) Image(logo, "Shop logo", Modifier.size(72.dp)) else IconTile(R.drawable.ic_storefront, size = 72.dp)
                    FilledTonalButton(pick) { Text(if (shop.logo == null) "Add logo" else "Change logo") }
                    if (shop.logo != null) TextButton({ shop = shop.copy(logo = null) }) { Text("Remove") }
                }
                Field("Shop name", shop.name, { shop = shop.copy(name = it) })
                Field("Address", shop.address, { shop = shop.copy(address = it) }, lines = 2)
                Field("Phone", shop.phone, { shop = shop.copy(phone = it) }, KeyboardType.Phone)
                Field("Email (optional)", shop.email, { shop = shop.copy(email = it) }, KeyboardType.Email)
            }
            Panel("UPI") {
                Hint("Unpaid invoices get a QR code with the amount filled in.")
                Field("UPI ID, like name@bank", shop.upiId, { shop = shop.copy(upiId = it) }, KeyboardType.Email)
            }
            Panel("GST") {
                Hint("Leave the GST number empty if the shop is not registered. With it, the amounts you enter count as including GST, and new invoices show the tax inside them as half CGST and half SGST.")
                Field("GST number (GSTIN)", shop.gstin, { shop = shop.copy(gstin = it.uppercase()) }, KeyboardType.Ascii)
                if (shop.gstin.isNotBlank()) {
                    Field("GST rate (%)", rate, { rate = it }, KeyboardType.Decimal, error = "Check the GST rate".takeIf { gst == null })
                    Field("HSN or SAC code for services", shop.gstCode, { shop = shop.copy(gstCode = it) }, KeyboardType.Ascii)
                    Field("State and code, like Kerala, 32", shop.state, { shop = shop.copy(state = it) })
                }
            }
            Panel("Bottom of the invoice") { Field("Text (optional)", shop.footer, { shop = shop.copy(footer = it) }, lines = 2) }
        }
    }
}

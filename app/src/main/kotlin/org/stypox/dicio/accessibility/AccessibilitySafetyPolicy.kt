package org.stypox.dicio.accessibility

/**
 * Pure-Kotlin safety gate enforced across all universal accessibility features (generic screen
 * control, UI snapshots, text input, and Kev / local LLM multi-step piloting).
 *
 * Ensures Dicio never inspects or drives password managers, permission/biometric prompts,
 * banking apps, or irreversible destructive/financial actions.
 */
object AccessibilitySafetyPolicy {

    private val BLOCKED_PACKAGE_SUBSTRINGS = listOf(
        "keepass",
        "bitwarden",
        "proton.android.pass",
        "1password",
        "onepassword",
        "lastpass",
        "authy",
        "aegis",
        "authenticator",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.systemui.biometrics",
        "wallet",
        "paypal",
        "revolut",
        "intesa",
        "unicredit",
        "fineco",
        "poste",
        "banking",
    )

    private val BLOCKED_ACTION_KEYWORDS = listOf(
        "factory reset",
        "erase all",
        "wipe",
        "delete all",
        "reset phone",
        "ripristino dati",
        "ripristina telefono",
        "cancella tutti",
        "elimina tutti",
        "uninstall",
        "disinstalla",
        "purchase",
        "acquista",
        "pay now",
        "paga ora",
        "conferma pagamento",
        "bonifico",
        "autorizza pagamento",
        "grant permission",
        "concedi autorizzazione",
        "consenti sempre",
    )

    fun isPackageBlocked(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val lower = packageName.lowercase()
        return BLOCKED_PACKAGE_SUBSTRINGS.any { lower.contains(it) }
    }

    fun isActionBlocked(label: CharSequence?): Boolean {
        if (label.isNullOrBlank()) return false
        val lower = label.toString().lowercase()
        return BLOCKED_ACTION_KEYWORDS.any { lower.contains(it) }
    }

    fun isSensitiveNode(isPassword: Boolean, packageName: String?): Boolean =
        isPassword || isPackageBlocked(packageName)
}

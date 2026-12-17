package org.groschen.app

/**
 * Where the platform keeps the encrypted vault key, as it appears in a German sentence ("... verschlüsselt [name]
 * gespeichert"). Android: `im AndroidKeyStore`. iOS: `im iOS-Schlüsselbund`.
 */
internal expect val secureKeyStoreName: String

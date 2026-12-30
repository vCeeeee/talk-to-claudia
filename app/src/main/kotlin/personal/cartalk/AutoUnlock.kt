package personal.cartalk

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Off unless the owner turns it on: types the phone's own PIN when the tile is pressed while the phone is locked. Only
 * with Android Auto running and the chosen car connected over Bluetooth. Whoever has the phone and the car gets in.
 * The owner can do without the car, and then anything that runs Android Auto is enough, a computer included.
 *
 * The PIN is encrypted with a key that never leaves the phone's key store. It is never logged, not even its length.
 */
class AutoUnlock(private val context: Context) {
    private val prefs = context.getSharedPreferences("unlock", Context.MODE_PRIVATE)

    /** A PIN is stored. */
    val on get() = prefs.contains(PIN)

    /** The PIN was typed and didn't unlock the phone. Repeating a wrong one would lock it for longer and longer, so stop. */
    val rejected get() = prefs.getBoolean(REJECTED, false)

    /** The owner chose to do without a car. */
    val anyCar get() = prefs.getBoolean(ANY_CAR, false)

    /** It's settled when the PIN may be typed. */
    val ready get() = anyCar || carAddress != null

    val carName: String? get() = prefs.getString(CAR_NAME, null)
    private val carAddress get() = prefs.getString(CAR, null)

    /** Written before the last key is pressed, and at once, so nothing that happens then can lose it. */
    @SuppressLint("ApplySharedPref")
    fun doubt() {
        prefs.edit().putBoolean(REJECTED, true).commit()
    }

    fun trust() = prefs.edit().remove(REJECTED).apply()

    /** False if this phone's key store doesn't work. */
    fun save(pin: String): Boolean = try {
        val cipher = Cipher.getInstance(AES).apply { init(Cipher.ENCRYPT_MODE, key() ?: newKey()) }
        val secret = cipher.doFinal(pin.toByteArray())
        prefs.edit().putString(PIN, encode(cipher.iv) + ":" + encode(secret)).remove(REJECTED).apply()
        true
    } catch (e: GeneralSecurityException) {
        Report.add("Couldn't store the PIN: ${e.javaClass.simpleName}")
        false
    } catch (e: ProviderException) { // the key store itself failed
        Report.add("Couldn't store the PIN: ${e.javaClass.simpleName}")
        false
    }

    fun forget() {
        prefs.edit().remove(PIN).remove(REJECTED).apply()
        try {
            store().deleteEntry(KEY)
        } catch (e: GeneralSecurityException) {
            Report.add("Couldn't delete the key: ${e.javaClass.simpleName}")
        } catch (e: ProviderException) {
            Report.add("Couldn't delete the key: ${e.javaClass.simpleName}")
        }
    }

    fun pin(): String? = try {
        val (iv, secret) = prefs.getString(PIN, null).orEmpty().split(":").map { Base64.decode(it, Base64.NO_WRAP) }
        val cipher = Cipher.getInstance(AES).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
        String(cipher.doFinal(secret))
    } catch (e: GeneralSecurityException) {
        Report.add("Couldn't read the PIN: ${e.javaClass.simpleName}")
        null
    } catch (e: ProviderException) {
        Report.add("Couldn't read the PIN: ${e.javaClass.simpleName}")
        null
    } catch (_: IndexOutOfBoundsException) {
        null
    }

    /** Why the PIN must not be typed now, or null if it may. */
    fun whyNot(): String? = when {
        !on -> "it's off"
        rejected -> "it was wrong last time"
        !context.app.car.connectedNow() -> "Android Auto isn't running"
        anyCar -> null
        !mayUseBluetooth -> "Bluetooth isn't allowed"
        !carConnected -> "the chosen car isn't connected"
        else -> null
    }

    // ---- the car ----

    val mayUseBluetooth
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    val carConnected get() = pairedDevices().any { it.address == carAddress && it.connected }

    @SuppressLint("MissingPermission")
    fun choose(car: BluetoothDevice) =
        prefs.edit().putString(CAR, car.address).putString(CAR_NAME, car.name ?: car.address).remove(ANY_CAR).apply()

    fun chooseAnyCar() = prefs.edit().putBoolean(ANY_CAR, true).remove(CAR).remove(CAR_NAME).apply()

    @SuppressLint("MissingPermission")
    fun pairedDevices(): List<BluetoothDevice> = try {
        if (!mayUseBluetooth) emptyList()
        else context.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty()
            .sortedBy { it.name.orEmpty().lowercase() }
    } catch (e: SecurityException) {
        Report.add("Bluetooth isn't allowed: ${e.javaClass.simpleName}")
        emptyList()
    }

    /** Android has this question, but not in its official list. If it ever goes away, no car counts as connected. */
    val BluetoothDevice.connected: Boolean
        @SuppressLint("DiscouragedPrivateApi", "PrivateApi")
        get() = try {
            BluetoothDevice::class.java.getMethod("isConnected").invoke(this) as Boolean
        } catch (e: ReflectiveOperationException) {
            Report.add("Can't tell whether the car is connected: ${e.javaClass.simpleName}")
            false
        }

    // ---- the key ----

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun key() = store().getKey(KEY, null) as SecretKey?

    private fun newKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }
            .generateKey()
    }

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private companion object {
        const val KEY = "unlock-pin"
        const val AES = "AES/GCM/NoPadding"
        const val PIN = "pin"
        const val REJECTED = "rejected"
        const val CAR = "car"
        const val CAR_NAME = "carName"
        const val ANY_CAR = "anyCar"
    }
}

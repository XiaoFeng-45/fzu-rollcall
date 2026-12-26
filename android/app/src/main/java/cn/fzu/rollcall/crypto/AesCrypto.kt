package cn.fzu.rollcall.crypto

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 晚点名与统一身份认证（SSO）共用 AES-128 加解密工具。
 *
 * 说明：Java JCA 中的 AES/CBC/PKCS5Padding 与 AES/ECB/PKCS5Padding 对 16 字节分组执行
 * 标准 PKCS#7 填充，无需额外引入第三方密码学库。
 */
object AesCrypto {

    // 考勤接口参数加解密约定密钥（KEY 与 IV 均为同一 16 字节序列）
    private val CBC_KEY_BYTES: ByteArray = "apexinfoapexinfo".toByteArray(Charsets.UTF_8)
    private val CBC_KEY_SPEC = SecretKeySpec(CBC_KEY_BYTES, "AES")
    private val CBC_IV_SPEC = IvParameterSpec(CBC_KEY_BYTES)

    private const val TRANSFORMATION_CBC = "AES/CBC/PKCS5Padding"
    private const val TRANSFORMATION_ECB = "AES/ECB/PKCS5Padding"
    private val WHITESPACE_REGEX = Regex("\\s+")

    /**
     * 使用 AES-128-CBC + PKCS7 加密考勤请求载荷，并编码为单行 Base64 字符串。
     */
    fun encryptCbc(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION_CBC)
        cipher.init(Cipher.ENCRYPT_MODE, CBC_KEY_SPEC, CBC_IV_SPEC)
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(encrypted)
    }

    /**
     * 将 Base64 密文执行 AES-128-CBC 解密并还原 UTF-8 明文。
     */
    fun decryptCbc(base64: String): String {
        val cipherBytes = Base64.getDecoder().decode(base64.replace(WHITESPACE_REGEX, ""))
        val cipher = Cipher.getInstance(TRANSFORMATION_CBC)
        cipher.init(Cipher.DECRYPT_MODE, CBC_KEY_SPEC, CBC_IV_SPEC)
        val decrypted = cipher.doFinal(cipherBytes)
        return String(decrypted, Charsets.UTF_8)
    }

    /**
     * 用于 SSO 登录表单加密：将 Base64 格式的 16 字节动态密钥解码后，执行 AES-128-ECB + PKCS7 加密。
     */
    fun encryptEcb(keyBase64: String, plaintext: String): String {
        val keyBytes = Base64.getDecoder().decode(keyBase64.replace(WHITESPACE_REGEX, ""))
        require(keyBytes.size == 16) { "AES-128-ECB 密钥解码后必须为 16 字节" }
        val keySpec = SecretKeySpec(keyBytes, "AES")
        val cipher = Cipher.getInstance(TRANSFORMATION_ECB)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec)
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(encrypted)
    }
}

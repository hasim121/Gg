package com.example

import com.example.brain.ConversationContextManager
import com.example.brain.GeminiApiService
import com.example.brain.GeminiAuthResult
import com.example.brain.GeminiSseParser
import com.example.brain.GeminiStreamEvent
import com.example.brain.TaskPlanner
import com.example.coding.CodeEditorOperations
import com.example.coding.CodeLanguageFormat
import com.example.coding.CodeValidationEngine
import com.example.coding.ProjectTemplateGenerator
import com.example.coding.WorkspaceStorageAndZipEngine
import com.example.core.database.AuditLogRepository
import com.example.core.database.CodingFileEntity
import com.example.core.database.MessageEntity
import com.example.core.security.AesGcmCipher
import com.example.core.security.SecureApiKeyStore
import com.example.core.settings.AssistantLanguage
import com.example.screen.ScreenRedactionEngine
import com.example.voice.WakePhraseMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MayraCoreVerificationTest {

    @Test
    fun opaqueCredentialValidationAcceptsSymbolsAndTrimsOnlyWhitespace() {
        assertNull(SecureApiKeyStore.normalizeCredential("   "))
        assertNull(SecureApiKeyStore.normalizeCredential(""))
        val raw = "  AIzaSyB-Test_Key+123/==  "
        assertEquals("AIzaSyB-Test_Key+123/==", SecureApiKeyStore.normalizeCredential(raw))
        assertEquals("short!@#1", SecureApiKeyStore.normalizeCredential("short!@#1"))
        val masked = SecureApiKeyStore.maskCredential("AIzaSyB-Test_Key1234")
        assertTrue(masked.endsWith("1234"))
        assertFalse(masked.contains("AIzaSyB"))
    }

    @Test
    fun aes256GcmCipherRoundTripPreservesOpaqueApiKey() {
        val cipher = AesGcmCipher("test_alias")
        val original = "AIzaSyD9_Opaque+Test/Key=12345!"
        val encrypted = cipher.encryptString(original)
        assertNotEquals(original, encrypted.ciphertextBase64)
        val decrypted = cipher.decryptString(encrypted)
        assertEquals(original, decrypted)
    }

    @Test
    fun geminiApiErrorClassificationDistinguishesFailures() {
        val api = GeminiApiService()
        val invalid = api.classifyHttpError(400, """{"error":{"message":"API key not valid. Please pass a valid API key."}}""")
        assertTrue(invalid is GeminiAuthResult.InvalidCredentials)

        val quota = api.classifyHttpError(429, """{"error":{"message":"Quota exceeded"}}""")
        assertTrue(quota is GeminiAuthResult.QuotaExceeded429)

        val perm = api.classifyHttpError(403, """{"error":{"message":"Permission denied for this resource"}}""")
        assertTrue(perm is GeminiAuthResult.PermissionRestricted)

        val configErr = api.classifyHttpError(403, """{"error":{"message":"Generative Language API has not been used in project before or it is disabled."}}""")
        assertTrue(configErr is GeminiAuthResult.ApiConfigurationError)

        val modelErr = api.classifyHttpError(404, """{"error":{"message":"Model not found"}}""")
        assertTrue(modelErr is GeminiAuthResult.ModelUnavailable)
    }

    @Test
    fun sseParserExtractsTextDeltasAndFunctionCalls() {
        val parser = GeminiSseParser()
        val textEvents = parser.parseDataLine("""data: {"candidates":[{"content":{"parts":[{"text":"হ্যালো মায়রা"}]}}]}""")
        assertEquals(1, textEvents.size)
        assertEquals("হ্যালো মায়রা", (textEvents[0] as GeminiStreamEvent.TextDelta).text)

        val toolEvents = parser.parseDataLine("""data: {"candidates":[{"content":{"parts":[{"functionCall":{"name":"open_app","args":{"app_name":"YouTube"}}}]}}]}""")
        assertEquals(1, toolEvents.size)
        val fc = (toolEvents[0] as GeminiStreamEvent.FunctionCall).call
        assertEquals("open_app", fc.name)
        assertEquals("YouTube", (fc.args["app_name"] as? kotlinx.serialization.json.JsonPrimitive)?.content)
    }

    @Test
    fun wakePhraseMatcherDetectsEnglishAndBengaliWithCooldown() {
        val matcher = WakePhraseMatcher()
        val en = matcher.match("Hey MAYRA open YouTube", sensitivity = 0.7f, cooldownMs = 2000L)
        assertTrue(en.matched)
        assertEquals("open YouTube", en.trailingCommand)

        val dup = matcher.match("Hey MAYRA", sensitivity = 0.7f, cooldownMs = 2000L)
        assertFalse(dup.matched)

        matcher.resetCooldown()
        val bn = matcher.match("হেই মায়রা আমার স্ক্রিনটা দেখো", sensitivity = 0.7f, cooldownMs = 2000L)
        assertTrue(bn.matched)
        assertEquals("আমার স্ক্রিনটা দেখো", bn.trailingCommand)
    }

    @Test
    fun taskPlannerAndContextManagerSupportMultilingualIntents() {
        val planner = TaskPlanner()
        val openIntent = planner.detectFastLocalIntent("Open YouTube")
        assertTrue(openIntent is TaskPlanner.PlannedIntent.OpenApp)
        assertEquals("YouTube", (openIntent as TaskPlanner.PlannedIntent.OpenApp).appQuery)

        val bnScreenIntent = planner.detectFastLocalIntent("আমার স্ক্রিনটা দেখো")
        assertTrue(bnScreenIntent is TaskPlanner.PlannedIntent.InspectScreen)

        val ctxMgr = ConversationContextManager()
        val sys = ctxMgr.buildSystemInstruction(AssistantLanguage.AUTO, screenContextAvailable = true)
        assertTrue(sys.contains("MAYRA AI"))
        val windowed = ctxMgr.selectContextWindow(
            listOf(
                MessageEntity(conversationId = 1, role = "user", content = "Hi"),
                MessageEntity(conversationId = 1, role = "model", content = "Hello!")
            )
        )
        assertEquals(2, windowed.size)
    }

    @Test
    fun screenRedactionAndAuditSanitizationMaskSensitiveData() {
        val redactor = ScreenRedactionEngine()
        val raw = "Your OTP is 482910\npassword: MySecretPass!\nAIzaSyFakeKey1234567890"
        val res = redactor.redact(raw, enabled = true)
        assertFalse(res.sanitizedText.contains("482910"))
        assertFalse(res.sanitizedText.contains("MySecretPass!"))
        assertFalse(res.sanitizedText.contains("AIzaSyFakeKey1234567890"))
        assertTrue(res.redactedItemsCount >= 3)
        assertTrue(redactor.isSensitiveActionText("Confirm Payment"))

        val sanitizedAudit = AuditLogRepository.sanitizeSensitiveStrings("key=AIzaSyAbCdEf12345678 otp=998877")
        assertFalse(sanitizedAudit.contains("AIzaSyAbCdEf12345678"))
        assertFalse(sanitizedAudit.contains("998877"))
    }

    @Test
    fun codingStudioSupportsAll13FormatsUndoRedoValidationAndZip() {
        assertEquals(13, CodeLanguageFormat.entries.size)
        CodeLanguageFormat.entries.forEach { fmt ->
            val starter = ProjectTemplateGenerator.generateStarterTemplate(fmt, "MayraTest")
            assertTrue(starter.isNotBlank())
        }

        val ops = CodeEditorOperations()
        ops.recordChange("val a = 1", "val a = 2")
        assertTrue(ops.canUndo())
        assertEquals("val a = 1", ops.undo("val a = 2"))
        assertEquals("val a = 2", ops.redo("val a = 1"))

        val validator = CodeValidationEngine()
        val jsonOk = validator.validate("""{"ok": true}""", CodeLanguageFormat.JSON)
        assertTrue(jsonOk.none { it.severity == "ERROR" })
        val jsonBad = validator.validate("""{"ok": """, CodeLanguageFormat.JSON)
        assertTrue(jsonBad.any { it.severity == "ERROR" })

        val zipEngine = WorkspaceStorageAndZipEngine()
        val files = listOf(
            CodingFileEntity(projectName = "Demo", fileName = "Main.kt", languageId = "kotlin", content = "fun main() {}")
        )
        val zipBytes = zipEngine.createZipBytes(files)
        val restored = zipEngine.readZipEntries(zipBytes)
        assertEquals(1, restored.size)
        assertNotNull(restored.firstOrNull())
        assertEquals("Main.kt", restored[0].fileName)
        assertEquals("fun main() {}", restored[0].content)
    }
}

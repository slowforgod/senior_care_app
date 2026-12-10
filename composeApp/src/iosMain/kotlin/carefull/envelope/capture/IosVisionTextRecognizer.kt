@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package carefull.envelope.capture

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.useContents
import kotlinx.cinterop.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import platform.Foundation.NSError
import platform.ImageIO.kCGImagePropertyOrientationUp
import platform.Vision.VNImageRequestHandler
import platform.Vision.VNRecognizeTextRequest
import platform.Vision.VNRecognizeTextRequestRevision3
import platform.Vision.VNRecognizedText
import platform.Vision.VNRecognizedTextObservation
import platform.Vision.VNRequestTextRecognitionLevelAccurate

/**
 * Apple Vision 기기 내 인식(T4 §2.2): `VNRecognizeTextRequest` Revision3(iOS 16+, 한국어), accurate, `ko-KR`·`en-US`
 * (ml·mL 등 라틴 단위). 입력은 이미 똑바로 세운 정규화 이미지이므로 방향은 `.up`. 네트워크를 쓰지 않는다(AC-23).
 * 신뢰도는 버린다(추측값 판정은 파서 몫). 코루틴이 취소되면 `VNRequest.cancel()`.
 */
class IosVisionTextRecognizer : EnvelopeTextRecognizer {
    override suspend fun recognize(photo: EnvelopePhoto): OcrOutcome {
        val image = (photo as? IosEnvelopePhoto)?.takeUnless { it.isReleased }?.uprightImage ?: return OcrOutcome.Failed(OcrFailure.EngineError)
        val cg = image.CGImage ?: return OcrOutcome.Failed(OcrFailure.EngineError)
        val request = VNRecognizeTextRequest()
        request.revision = VNRecognizeTextRequestRevision3
        request.recognitionLevel = VNRequestTextRecognitionLevelAccurate
        request.usesLanguageCorrection = true
        if (!supportsKorean(request)) return OcrOutcome.Failed(OcrFailure.Unsupported)
        request.recognitionLanguages = LANGUAGES

        return coroutineScope {
            val work = async(Dispatchers.Default) {
                val handler = VNImageRequestHandler(cGImage = cg, orientation = kCGImagePropertyOrientationUp, options = emptyMap<Any?, Any>())
                val ok = memScoped {
                    val err = alloc<ObjCObjectVar<NSError?>>()
                    handler.performRequests(listOf(request), err.ptr)
                }
                if (!ok) return@async OcrOutcome.Failed(OcrFailure.EngineError)
                val rows = request.results.orEmpty().mapNotNull { (it as? VNRecognizedTextObservation)?.toRow() }
                if (rows.isEmpty()) OcrOutcome.NoText else OcrOutcome.Recognized(EnvelopeOcrText(rows))
            }
            try {
                work.await()
            } catch (e: CancellationException) {
                request.cancel()
                throw e
            }
        }
    }

    private fun supportsKorean(request: VNRecognizeTextRequest): Boolean = memScoped {
        val err = alloc<ObjCObjectVar<NSError?>>()
        val langs = request.supportedRecognitionLanguagesAndReturnError(err.ptr)
        langs.orEmpty().any { it == KOREAN }
    }

    private fun VNRecognizedTextObservation.toRow(): RecognizedRow? {
        val text = (topCandidates(1u).firstOrNull() as? VNRecognizedText)?.string ?: return null
        // Vision boundingBox: 0..1, 왼쪽 아래 원점 → 왼쪽 위 원점
        return boundingBox.useContents {
            RecognizedRow(
                text,
                OcrBox(
                    left = origin.x.toFloat(),
                    top = (1.0 - (origin.y + size.height)).toFloat(),
                    right = (origin.x + size.width).toFloat(),
                    bottom = (1.0 - origin.y).toFloat(),
                ),
            )
        }
    }

    companion object {
        const val KOREAN = "ko-KR"
        val LANGUAGES = listOf(KOREAN, "en-US")
    }
}

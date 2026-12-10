package carefull.envelope.capture

import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * ML Kit 기기 내 한국어 인식(T4 §2.2). 번들 모델 `com.google.mlkit:text-recognition-korean`만 쓴다(Play Services 다운로드 방식
 * 금지: 첫 사용 전 결과 없음, AC-23 위반). 입력은 이미 똑바로 세운 정규화 비트맵(회전 0). recognizer는 호출마다 만들고
 * 닫는다(상주 메모리 회피). ML Kit `Task`는 취소할 수 없으므로 코루틴이 취소되면 결과를 버리고, 비트맵은 작업 완료
 * 콜백 뒤에만 지운다([AndroidEnvelopePhoto.endUse]).
 */
class MlKitTextRecognizer : EnvelopeTextRecognizer {
    override suspend fun recognize(photo: EnvelopePhoto): OcrOutcome {
        val android = photo as? AndroidEnvelopePhoto ?: return OcrOutcome.Failed(OcrFailure.EngineError)
        val bitmap = android.beginUse() ?: return OcrOutcome.Failed(OcrFailure.EngineError)
        val recognizer = try {
            TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        } catch (e: Exception) {
            android.endUse()
            return OcrOutcome.Failed(OcrFailure.Unsupported)
        }
        val width = bitmap.width.toFloat()
        val height = bitmap.height.toFloat()
        return suspendCancellableCoroutine { cont ->
            val task = try {
                recognizer.process(InputImage.fromBitmap(bitmap, 0))
            } catch (e: Exception) {
                recognizer.close()
                android.endUse()
                cont.resume(OcrOutcome.Failed(OcrFailure.EngineError))
                return@suspendCancellableCoroutine
            }
            task.addOnCompleteListener { done ->
                recognizer.close()
                android.endUse()
                if (!cont.isActive) return@addOnCompleteListener // 취소됨: 결과를 버린다
                val outcome = if (done.isSuccessful) {
                    val rows = done.result?.let { toRows(it, width, height) }.orEmpty()
                    if (rows.isEmpty()) OcrOutcome.NoText else OcrOutcome.Recognized(EnvelopeOcrText(rows))
                } else {
                    OcrOutcome.Failed(OcrFailure.EngineError) // 예외 메시지는 버린다(OCR 텍스트가 섞일 수 있음)
                }
                cont.resume(outcome)
            }
        }
    }

    private fun toRows(text: Text, width: Float, height: Float): List<RecognizedRow> =
        text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            RecognizedRow(line.text, OcrBox(box.left / width, box.top / height, box.right / width, box.bottom / height))
        }
}

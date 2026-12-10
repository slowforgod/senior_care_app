package carefull.feature.medication.envelope

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * 앱이 화면에서 완전히 벗어났다(iOS scenePhase .background, Android Activity onStop). 확인 화면까지 들고 있던 사진을 놓는다
 * (D-11, AC-21). 시스템 카메라·선택기가 앞에 있는 동안의 정지는 ViewModel이 무시한다.
 */
object EnvelopeSignals {
    private val stoppedFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val stopped: SharedFlow<Unit> = stoppedFlow.asSharedFlow()

    fun appStopped() { stoppedFlow.tryEmit(Unit) }
}

@file:OptIn(ExperimentalForeignApi::class)

package carefull.envelope.capture

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.AVFoundation.AVAuthorizationStatusAuthorized
import platform.AVFoundation.AVAuthorizationStatusDenied
import platform.AVFoundation.AVAuthorizationStatusNotDetermined
import platform.AVFoundation.AVAuthorizationStatusRestricted
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.authorizationStatusForMediaType
import platform.AVFoundation.requestAccessForMediaType
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSURL
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.UIImage
import platform.UIKit.UIImagePickerController
import platform.UIKit.UIImagePickerControllerCameraDevice
import platform.UIKit.UIImagePickerControllerDelegateProtocol
import platform.UIKit.UIImagePickerControllerOriginalImage
import platform.UIKit.UIImagePickerControllerSourceType
import platform.UIKit.UINavigationControllerDelegateProtocol
import platform.UIKit.UIViewController
import platform.darwin.NSObject
import kotlin.coroutines.resume

/**
 * iOS 촬영·첨부(T4 §5.1). 카메라는 시스템 `UIImagePickerController`(사진 모드, 편집 없음), 갤러리는 out-of-process
 * `PHPickerViewController`(사진 라이브러리 권한 없음, 1장). 받은 사진은 메모리에서 바로 정규화한다
 * ([IosImageNormalizer]): `loadFileRepresentation`·앨범 쓰기·파일 쓰기를 하지 않는다. `NSPhotoLibrary(Add)UsageDescription`은
 * 넣지 않는다(앱이 앨범에 쓸 수 없게 하는 실수 방지 장치). 카메라 문구는 scripts/gen-ios-project.rb의
 * `INFOPLIST_KEY_NSCameraUsageDescription`.
 */
class IosEnvelopePhotoSource : EnvelopePhotoSource {
    // 표시 중인 delegate(약한 참조로만 잡히므로 콜백까지 여기서 붙든다)
    private var activeDelegate: NSObject? = null

    override suspend fun cameraAccess(): CameraAccess {
        if (!UIImagePickerController.isSourceTypeAvailable(CAMERA)) return CameraAccess.Unavailable
        return when (AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo)) {
            AVAuthorizationStatusAuthorized -> CameraAccess.Granted
            AVAuthorizationStatusNotDetermined -> CameraAccess.NotDetermined
            AVAuthorizationStatusRestricted -> CameraAccess.Restricted
            AVAuthorizationStatusDenied -> CameraAccess.Denied
            else -> CameraAccess.Denied
        }
    }

    override suspend fun requestCameraAccess(): CameraAccess {
        val now = cameraAccess()
        if (now != CameraAccess.NotDetermined) return now
        val granted = suspendCancellableCoroutine { cont ->
            AVCaptureDevice.requestAccessForMediaType(AVMediaTypeVideo) { ok -> if (cont.isActive) cont.resume(ok) }
        }
        return if (granted) CameraAccess.Granted else cameraAccess()
    }

    override suspend fun capture(): CaptureOutcome {
        when (requestCameraAccess()) {
            CameraAccess.Granted -> Unit
            CameraAccess.Unavailable -> return CaptureOutcome.CameraUnavailable
            else -> return CaptureOutcome.CameraDenied
        }
        val image: UIImage = withContext(Dispatchers.Main) { presentCamera() } ?: return CaptureOutcome.Cancelled
        return withContext(Dispatchers.Default) {
            IosImageNormalizer.fromCamera(image)?.let { CaptureOutcome.Photo(it) } ?: CaptureOutcome.Failed(CaptureFailure.DecodeFailed)
        }
    }

    override suspend fun pickFromGallery(): CaptureOutcome {
        val picked = withContext(Dispatchers.Main) { presentPicker() }
        val data = when (picked) {
            is Picked.Data -> picked.data
            Picked.Cancelled -> return CaptureOutcome.Cancelled
            Picked.Unavailable -> return CaptureOutcome.Failed(CaptureFailure.SourceUnavailable)
            Picked.NotImage -> return CaptureOutcome.Failed(CaptureFailure.DecodeFailed)
        }
        if (data.length > MAX_GALLERY_BYTES) return CaptureOutcome.Failed(CaptureFailure.TooLarge)
        return withContext(Dispatchers.Default) {
            IosImageNormalizer.fromEncoded(data)?.let { CaptureOutcome.Photo(it) } ?: CaptureOutcome.Failed(CaptureFailure.DecodeFailed)
        }
    }

    override fun openAppSettings() {
        val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
        UIApplication.sharedApplication.openURL(url, emptyMap<Any?, Any>(), null)
    }

    private suspend fun presentCamera(): UIImage? = suspendCancellableCoroutine { cont ->
        val host = topController()
        if (host == null) {
            cont.resume(null)
            return@suspendCancellableCoroutine
        }
        val picker = UIImagePickerController()
        picker.sourceType = CAMERA
        picker.mediaTypes = listOf(IMAGE_TYPE)
        picker.allowsEditing = false
        picker.cameraDevice = UIImagePickerControllerCameraDevice.UIImagePickerControllerCameraDeviceRear
        val delegate = CameraDelegate { image ->
            picker.dismissViewControllerAnimated(true, null)
            picker.delegate = null
            activeDelegate = null
            if (cont.isActive) cont.resume(image)
        }
        activeDelegate = delegate
        picker.delegate = delegate
        cont.invokeOnCancellation {
            platform.darwin.dispatch_async(platform.darwin.dispatch_get_main_queue()) {
                picker.delegate = null
                picker.dismissViewControllerAnimated(false, null)
                activeDelegate = null
            }
        }
        host.presentViewController(picker, animated = true, completion = null)
    }

    private suspend fun presentPicker(): Picked = suspendCancellableCoroutine { cont ->
        val host = topController()
        if (host == null) {
            cont.resume(Picked.Unavailable)
            return@suspendCancellableCoroutine
        }
        val config = PHPickerConfiguration().apply {
            filter = PHPickerFilter.imagesFilter
            selectionLimit = 1
        }
        val picker = PHPickerViewController(configuration = config)
        val delegate = PickerDelegate { result ->
            picker.dismissViewControllerAnimated(true, null)
            picker.delegate = null
            activeDelegate = null
            if (result == null) {
                if (cont.isActive) cont.resume(Picked.Cancelled)
                return@PickerDelegate
            }
            val provider = result.itemProvider
            if (!provider.hasItemConformingToTypeIdentifier(IMAGE_TYPE)) {
                if (cont.isActive) cont.resume(Picked.NotImage)
                return@PickerDelegate
            }
            // 메모리 표현만(`loadFileRepresentation`은 앱 tmp에 복사본을 만든다). 콜백은 임의의 큐에서 온다.
            provider.loadDataRepresentationForTypeIdentifier(IMAGE_TYPE) { data: NSData?, _: NSError? ->
                if (cont.isActive) cont.resume(if (data == null) Picked.Unavailable else Picked.Data(data))
            }
        }
        activeDelegate = delegate
        picker.delegate = delegate
        cont.invokeOnCancellation {
            platform.darwin.dispatch_async(platform.darwin.dispatch_get_main_queue()) {
                picker.delegate = null
                picker.dismissViewControllerAnimated(false, null)
                activeDelegate = null
            }
        }
        host.presentViewController(picker, animated = true, completion = null)
    }

    private sealed interface Picked {
        class Data(val data: NSData) : Picked
        data object Cancelled : Picked
        data object Unavailable : Picked
        data object NotImage : Picked
    }

    private class CameraDelegate(private val done: (UIImage?) -> Unit) :
        NSObject(), UIImagePickerControllerDelegateProtocol, UINavigationControllerDelegateProtocol {
        override fun imagePickerController(picker: UIImagePickerController, didFinishPickingMediaWithInfo: Map<Any?, *>) {
            done(didFinishPickingMediaWithInfo[UIImagePickerControllerOriginalImage] as? UIImage)
        }

        override fun imagePickerControllerDidCancel(picker: UIImagePickerController) = done(null)
    }

    private class PickerDelegate(private val done: (PHPickerResult?) -> Unit) : NSObject(), PHPickerViewControllerDelegateProtocol {
        override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
            done(didFinishPicking.firstOrNull() as? PHPickerResult)
        }
    }

    companion object {
        private val CAMERA = UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypeCamera
        private const val IMAGE_TYPE = "public.image"

        /** 갤러리 원본 상한 30MB(T4 §2.1). */
        val MAX_GALLERY_BYTES: ULong = 30uL * 1024uL * 1024uL

        /** Compose 화면 위에 떠 있는 가장 위의 controller. */
        internal fun topController(): UIViewController? {
            var top = IosPhotoPrivacyShield.keyWindow()?.rootViewController ?: return null
            while (true) top = top.presentedViewController ?: return top
        }
    }
}

/** iOS 약봉투 플랫폼 묶음(`App(envelope = { IosEnvelopePlatform.create() })`). */
object IosEnvelopePlatform {
    fun create(): EnvelopePlatform = EnvelopePlatform(IosEnvelopePhotoSource(), IosVisionTextRecognizer(), IosPhotoPrivacyShield())
}

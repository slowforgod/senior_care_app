@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package carefull.envelope.capture

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ptr
import kotlinx.cinterop.useContents
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFMutableDataRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.CoreGraphics.CGPointMake
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSMutableData
import platform.Foundation.NSNumber
import platform.Foundation.NSString
import platform.Foundation.create
import platform.ImageIO.CGImageDestinationAddImage
import platform.ImageIO.CGImageDestinationCreateWithData
import platform.ImageIO.CGImageDestinationFinalize
import platform.ImageIO.kCGImagePropertyOrientation
import platform.UIKit.NSFontAttributeName
import platform.UIKit.NSForegroundColorAttributeName
import platform.UIKit.UIColor
import platform.UIKit.UIFont
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UIImage
import platform.UIKit.UIImageOrientation
import platform.UIKit.UIRectFill
import platform.UIKit.drawAtPoint

/** 센티널 규칙(T4 §7)의 합성 약봉투 글자. 이미지는 시험 안에서 메모리로만 그린다(파일 fixture·실제 환자명 없음). */
val SENTINEL_LINES = listOf("케어풀센티넬QX7", "1일 3회 3일분", "식후 30분", "1회 5ml 냉장보관")

/** 흰 바탕에 검은 글자 [lines]를 그린 똑바른 이미지(scale 1). */
fun drawEnvelope(lines: List<String> = SENTINEL_LINES, width: Double = 1200.0, height: Double = 900.0, fontSize: Double = 64.0): UIImage {
    val format = UIGraphicsImageRendererFormat.preferredFormat().apply { scale = 1.0; opaque = true }
    return UIGraphicsImageRenderer(size = CGSizeMake(width, height), format = format).imageWithActions { _ ->
        UIColor.whiteColor.setFill()
        UIRectFill(CGRectMake(0.0, 0.0, width, height))
        val attrs = mapOf<Any?, Any?>(NSFontAttributeName to UIFont.systemFontOfSize(fontSize), NSForegroundColorAttributeName to UIColor.blackColor)
        lines.forEachIndexed { i, s ->
            NSString.create(string = s).drawAtPoint(CGPointMake(60.0, 60.0 + i * fontSize * 1.8), withAttributes = attrs)
        }
    }
}

/**
 * [upright]를 EXIF 방향 [exif](3=180°, 6=시계 90°로 세워 보기, 8=반시계 90°)로 저장한 JPEG처럼 만든다: 픽셀은 그 방향의
 * 반대로 돌려 저장하고 태그를 붙인다. 정규화기가 태그를 반영하면 [upright]와 같은 방향이 된다.
 */
fun encodeJpegWithExif(upright: UIImage, exif: Int): NSMutableData {
    val stored = when (exif) {
        1 -> upright
        3 -> rotated(upright, UIImageOrientation.UIImageOrientationDown)
        6 -> rotated(upright, UIImageOrientation.UIImageOrientationLeft)
        8 -> rotated(upright, UIImageOrientation.UIImageOrientationRight)
        else -> error("unsupported exif $exif")
    }
    val data = NSMutableData()
    @Suppress("UNCHECKED_CAST")
    val cfData = CFBridgingRetain(data) as CFMutableDataRef
    @Suppress("UNCHECKED_CAST")
    val jpeg = CFBridgingRetain(NSString.create(string = "public.jpeg")) as CFStringRef
    val dest = checkNotNull(CGImageDestinationCreateWithData(cfData, jpeg, 1u, null))
    val props = CFDictionaryCreateMutable(null, 1, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
    val orientation = CFBridgingRetain(NSNumber(int = exif))
    CFDictionaryAddValue(props, kCGImagePropertyOrientation, orientation)
    CGImageDestinationAddImage(dest, stored.CGImage, props)
    check(CGImageDestinationFinalize(dest)) { "jpeg encode failed" }
    CFRelease(orientation); CFRelease(props); CFRelease(dest); CFRelease(jpeg); CFRelease(cfData)
    return data
}

/** [image]를 UIImage 방향 [orientation]으로 표시했을 때의 픽셀을 그린다(scale 1). */
fun rotated(image: UIImage, orientation: UIImageOrientation): UIImage {
    val tagged = UIImage.imageWithCGImage(image.CGImage, 1.0, orientation)
    return IosImageNormalizer.redraw(tagged, pixelWidthOf(tagged), pixelHeightOf(tagged), Int.MAX_VALUE)!!
}

fun pixelWidthOf(image: UIImage): Double = image.size.useContents { width } * image.scale
fun pixelHeightOf(image: UIImage): Double = image.size.useContents { height } * image.scale

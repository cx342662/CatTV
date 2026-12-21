#import <AVFoundation/AVFoundation.h>
#import <stdatomic.h>
#import "CTVIJKSurface.h"

static CVPixelBufferRef CTVCopyFrame(const IJKOverlay *frame) CF_RETURNS_RETAINED {
    if (!frame || frame->w < 1 || frame->h < 1 || frame->w > 8192 || frame->h > 8192) return NULL;
    if (frame->format == 0x4254565f || frame->format == 0x5f565442) {
        return frame->pixel_buffer ? CVPixelBufferRetain(frame->pixel_buffer) : NULL;
    }
    if (!frame->pitches || !frame->pixels || (frame->w & 1) || (frame->h & 1)) return NULL;
    const BOOL planar = frame->format == 0x30323449 || frame->format == 0x49343230;
    const BOOL nv12 = frame->format == 0x3231564e || frame->format == 0x4e563132;
    const size_t width = frame->w;
    const size_t height = frame->h;
    if ((!planar && !nv12) || frame->planes < (planar ? 3 : 2)) return NULL;
    for (int i = 0; i < (planar ? 3 : 2); i++) {
        if (!frame->pixels[i] || frame->pitches[i] < (planar && i ? width / 2 : width)) return NULL;
    }
    CVPixelBufferRef buffer = NULL;
    NSDictionary *attributes = @{(__bridge NSString *)kCVPixelBufferIOSurfacePropertiesKey: @{}};
    CVReturn result = CVPixelBufferCreate(NULL, width, height, kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
        (__bridge CFDictionaryRef)attributes, &buffer);
    if (result != kCVReturnSuccess) return NULL;
    if (CVPixelBufferLockBaseAddress(buffer, 0) != kCVReturnSuccess) {
        CVPixelBufferRelease(buffer);
        return NULL;
    }
    uint8_t *yBase = CVPixelBufferGetBaseAddressOfPlane(buffer, 0);
    uint8_t *uvBase = CVPixelBufferGetBaseAddressOfPlane(buffer, 1);
    const size_t yStride = CVPixelBufferGetBytesPerRowOfPlane(buffer, 0);
    const size_t uvStride = CVPixelBufferGetBytesPerRowOfPlane(buffer, 1);
    for (size_t y = 0; y < height; y++) {
        memcpy(yBase + y * yStride, frame->pixels[0] + y * frame->pitches[0], width);
    }
    for (size_t y = 0; y < height / 2; y++) {
        uint8_t *row = uvBase + y * uvStride;
        const uint8_t *u = frame->pixels[1] + y * frame->pitches[1];
        if (nv12) { memcpy(row, u, width); continue; }
        const uint8_t *v = frame->pixels[2] + y * frame->pitches[2];
        for (size_t x = 0; x < width / 2; x++) {
            row[2*x] = u[x];
            row[2*x+1] = v[x];
        }
    }
    CVPixelBufferUnlockBaseAddress(buffer, 0);
    return buffer;
}

@implementation CTVIJKSurface {
    atomic_bool _busy;
    BOOL _invalid;
    NSInteger _frameCount;
    CFTimeInterval _lastUpdate;
    CGFloat _fps;
}
@synthesize isThirdGLView = _isThirdGLView;
@synthesize scaleFactor = _scaleFactor;
@synthesize fps = _fps;

+ (Class)layerClass { return AVSampleBufferDisplayLayer.class; }

- (instancetype)initWithFrame:(CGRect)frame {
    if ((self = [super initWithFrame:frame])) {
        atomic_init(&_busy, false);
        _scaleFactor = 1;
        self.backgroundColor = UIColor.blackColor;
        self.contentMode = UIViewContentModeScaleAspectFit;
    }
    return self;
}

- (void)setContentMode:(UIViewContentMode)mode {
    [super setContentMode:mode];
    AVSampleBufferDisplayLayer *layer = (AVSampleBufferDisplayLayer *)self.layer;
    layer.videoGravity = mode == UIViewContentModeScaleAspectFill ? AVLayerVideoGravityResizeAspectFill :
        (mode == UIViewContentModeScaleToFill ? AVLayerVideoGravityResize : AVLayerVideoGravityResizeAspect);
}

- (UIImage *)snapshot { return nil; }

- (void)display_pixels:(IJKOverlay *)overlay {
    if (atomic_exchange(&_busy, true)) return;
    @autoreleasepool {
        CVPixelBufferRef pixels = CTVCopyFrame(overlay);
        if (!pixels) { atomic_store(&_busy, false); return; }
        dispatch_async(dispatch_get_main_queue(), ^{
            if (!self->_invalid) [self displayBuffer:pixels];
            CVPixelBufferRelease(pixels);
            atomic_store(&self->_busy, false);
        });
    }
}

- (void)displayBuffer:(CVPixelBufferRef)pixels {
    AVSampleBufferDisplayLayer *layer = (AVSampleBufferDisplayLayer *)self.layer;
    if (layer.status == AVQueuedSampleBufferRenderingStatusFailed || layer.requiresFlushToResumeDecoding) [layer flush];
    if (![layer isReadyForMoreMediaData]) return;
    CMVideoFormatDescriptionRef format = NULL;
    if (CMVideoFormatDescriptionCreateForImageBuffer(NULL, pixels, &format) != noErr) return;
    CMSampleTimingInfo timing = { kCMTimeInvalid, CMTimeMakeWithSeconds(CACurrentMediaTime(), 60000), kCMTimeInvalid };
    CMSampleBufferRef sample = NULL;
    OSStatus status = CMSampleBufferCreateReadyWithImageBuffer(NULL, pixels, format, &timing, &sample);
    CFRelease(format);
    if (status != noErr) return;
    CFArrayRef attachments = CMSampleBufferGetSampleAttachmentsArray(sample, true);
    if (attachments && CFArrayGetCount(attachments)) {
        CFMutableDictionaryRef first = (CFMutableDictionaryRef)CFArrayGetValueAtIndex(attachments, 0);
        CFDictionarySetValue(first, kCMSampleAttachmentKey_DisplayImmediately, kCFBooleanTrue);
    }
    [layer enqueueSampleBuffer:sample];
    CFRelease(sample);
    _frameCount++;
    CFTimeInterval now = CACurrentMediaTime();
    if (!_lastUpdate) _lastUpdate = now;
    if (now - _lastUpdate >= 1) {
        _fps = _frameCount / (now - _lastUpdate);
        _frameCount = 0;
        _lastUpdate = now;
    }
}

- (BOOL)displayedVideo {
    AVSampleBufferDisplayLayer *layer = (AVSampleBufferDisplayLayer *)self.layer;
    if (_invalid) return NO;
    if (@available(iOS 17.4, *)) return [layer isReadyForDisplay];
    return layer.status == AVQueuedSampleBufferRenderingStatusRendering;
}

- (void)invalidate {
    _invalid = YES;
    [(AVSampleBufferDisplayLayer *)self.layer flushAndRemoveImage];
}
@end

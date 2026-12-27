#import <CoreImage/CoreImage.h>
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
    if (!yBase || !uvBase || yStride < width || uvStride < width) {
        CVPixelBufferUnlockBaseAddress(buffer, 0);
        CVPixelBufferRelease(buffer);
        return NULL;
    }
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
    atomic_bool _invalid;
    NSUInteger _frameCount;
    CFTimeInterval _lastUpdate;
    CGFloat _fps;
    CIContext *_context;
    UIImageView *_imageView;
    dispatch_queue_t _queue;
    BOOL _received;
}
@synthesize isThirdGLView = _isThirdGLView;
@synthesize scaleFactor = _scaleFactor;
@synthesize fps = _fps;

- (instancetype)initWithFrame:(CGRect)frame {
    if ((self = [super initWithFrame:frame])) {
        atomic_init(&_busy, false);
        atomic_init(&_invalid, false);
        _scaleFactor = 1;
        self.backgroundColor = UIColor.blackColor;
        _imageView = [[UIImageView alloc] initWithFrame:self.bounds];
        _imageView.autoresizingMask = UIViewAutoresizingFlexibleWidth | UIViewAutoresizingFlexibleHeight;
        _imageView.clipsToBounds = YES;
        [self addSubview:_imageView];
        self.contentMode = UIViewContentModeScaleAspectFit;
        _context = [CIContext contextWithOptions:@{kCIContextCacheIntermediates: @NO}];
        _queue = dispatch_queue_create("com.cattv.ios.ijk.present", DISPATCH_QUEUE_SERIAL);
    }
    return self;
}

- (void)setContentMode:(UIViewContentMode)mode {
    [super setContentMode:mode];
    _imageView.contentMode = mode;
}

- (UIImage *)snapshot { return _imageView.image; }

- (void)display_pixels:(IJKOverlay *)overlay {
    if (!overlay || atomic_load(&_invalid) || atomic_exchange(&_busy, true)) return;
    @autoreleasepool {
        CVPixelBufferRef pixels = CTVCopyFrame(overlay);
#if DEBUG
        if (!_received) {
            NSLog(@"CatTV IJK video %dx%d, format=0x%08x, planes=%d, buffer=%d",
                  overlay->w, overlay->h, overlay->format, overlay->planes, pixels != NULL);
            _received = YES;
        }
#endif
        if (!pixels) { atomic_store(&_busy, false); return; }
        dispatch_async(_queue, ^{
            @autoreleasepool {
                if (atomic_load(&self->_invalid)) {
                    CVPixelBufferRelease(pixels);
                    atomic_store(&self->_busy, false);
                    return;
                }
                CIImage *image = [CIImage imageWithCVPixelBuffer:pixels];
                CGImageRef rendered = [self->_context createCGImage:image fromRect:image.extent];
                CVPixelBufferRelease(pixels);
                dispatch_async(dispatch_get_main_queue(), ^{
                    if (rendered) {
                        if (!atomic_load(&self->_invalid)) [self displayImage:rendered];
                        CGImageRelease(rendered);
                    }
                    atomic_store(&self->_busy, false);
                });
            }
        });
    }
}

- (void)displayImage:(CGImageRef)image {
    _imageView.image = [UIImage imageWithCGImage:image];
    _frameCount++;
    _displayedCount++;
    CFTimeInterval now = CACurrentMediaTime();
    if (!_lastUpdate) _lastUpdate = now;
    if (now - _lastUpdate >= 1) {
        _fps = _frameCount / (now - _lastUpdate);
        _frameCount = 0;
        _lastUpdate = now;
    }
}

- (BOOL)displayedVideo {
    CGImageRef image = _imageView.image.CGImage;
    return !atomic_load(&_invalid) && image && CGImageGetWidth(image) > 0 && CGImageGetHeight(image) > 0 &&
        _imageView.window != nil && !CGRectIsEmpty(_imageView.bounds);
}

- (void)invalidate {
    atomic_store(&_invalid, true);
    _imageView.image = nil;
}
@end

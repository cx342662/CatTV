#import "CTVEngine.h"
#import <IJKMediaFramework/IJKMediaFramework.h>
#import <MobileVLCKit/MobileVLCKit.h>
#import <Mpv/client.h>
#import <Mpv/render.h>
#import "CTVIJKSurface.h"

static void CTVFrameChanged(void *ctx) {
    dispatch_source_merge_data((__bridge dispatch_source_t)ctx, 1);
}

static void CTVReleaseFrame(void *info, const void *pixels, size_t size) {
    free((void *)pixels);
}

static CGImageRef CTVRender(mpv_render_context *context, int width, int height) CF_RETURNS_RETAINED {
    int size[] = {width, height};
    size_t stride = ((size_t)width * 4 + 63) & ~(size_t)63;
    size_t count = stride * height;
    void *pixels = NULL;
    if (posix_memalign(&pixels, 64, count) != 0) return NULL;
    mpv_render_param params[] = {
        {MPV_RENDER_PARAM_SW_SIZE, size},
        {MPV_RENDER_PARAM_SW_FORMAT, "bgr0"},
        {MPV_RENDER_PARAM_SW_STRIDE, &stride},
        {MPV_RENDER_PARAM_SW_POINTER, pixels},
        {MPV_RENDER_PARAM_INVALID, NULL}
    };
    if (mpv_render_context_render(context, params) < 0) {
        free(pixels);
        return NULL;
    }
    CGDataProviderRef provider = CGDataProviderCreateWithData(NULL, pixels, count, CTVReleaseFrame);
    if (!provider) { free(pixels); return NULL; }
    CGColorSpaceRef rgb = CGColorSpaceCreateDeviceRGB();
    CGImageRef image = CGImageCreate(width, height, 8, 32, stride, rgb,
        kCGBitmapByteOrder32Little | kCGImageAlphaNoneSkipFirst, provider, NULL, true, kCGRenderingIntentDefault);
    CGColorSpaceRelease(rgb);
    CGDataProviderRelease(provider);
    return image;
}

// libmpv must be able to service a render request while the control thread
// is inside mpv_get_property. Never wait for UIKit on the render queue, or
// enqueue an unbounded series of decoded images when UIKit is busy.
@interface CTVFrameSlot : NSObject
@property(atomic) CGSize dimensions;
@property(atomic) BOOL closed;
- (void)publish:(CGImageRef)image advanced:(BOOL)advanced;
- (id)take:(BOOL *)advanced;
@end

@implementation CTVFrameSlot {
    id _image;
    BOOL _advanced;
}

- (void)publish:(CGImageRef)image advanced:(BOOL)advanced {
    @synchronized (self) {
        _image = (__bridge id)image;
        _advanced |= advanced;
    }
}

- (id)take:(BOOL *)advanced {
    @synchronized (self) {
        id frame = _image;
        _image = nil;
        *advanced = _advanced;
        _advanced = NO;
        return frame;
    }
}
@end

@interface CTVEngine ()
@property(nonatomic, readwrite) UIView *surface;
@property(nonatomic, readwrite) BOOL playing;
@property(nonatomic, readwrite) BOOL failed;
@property(nonatomic, readwrite) BOOL ended;
@property(nonatomic, readwrite) BOOL videoOutput;
@property(nonatomic, readwrite) NSInteger frameSerial;
@property(nonatomic, readwrite) double position;
@property(nonatomic, readwrite) double duration;
@end

@implementation CTVEngine {
    NSString *_name;
    IJKFFMoviePlayerController *_ijk;
    CTVIJKSurface *_ijkSurface;
    VLCMediaPlayer *_vlc;
    mpv_handle *_mpv;
    mpv_render_context *_renderer;
    dispatch_queue_t _renderQueue;
    dispatch_source_t _frames;
    dispatch_source_t _display;
    CTVFrameSlot *_slot;
    BOOL _loaded;
    BOOL _closed;
    BOOL _paused;
    BOOL _appliedRate;
    CGSize _lastSize;
    CGSize _lastVideo;
}

- (instancetype)initWithName:(NSString *)name {
    if ((self = [super init])) {
        _name = [name copy];
        _speed = 1;
        _volume = 1;
        _surface = [[UIView alloc] initWithFrame:CGRectMake(0, 0, 320, 180)];
        _surface.clipsToBounds = YES;
        _surface.backgroundColor = UIColor.blackColor;
        _surface.layer.contentsGravity = kCAGravityResizeAspect;
    }
    return self;
}

- (BOOL)openURL:(NSURL *)url {
    if (_closed || _mpv || _ijk || _vlc) return NO;
    if (!url.isFileURL && ![@[@"http", @"https"] containsObject:url.scheme.lowercaseString]) return NO;
    if ([_name isEqualToString:@"IJK"]) {
        [IJKFFMoviePlayerController setLogReport:NO];
        [IJKFFMoviePlayerController setLogLevel:k_IJK_LOG_SILENT];
        IJKFFOptions *options = [IJKFFOptions optionsByDefault];
        BOOL software = [NSUserDefaults.standardUserDefaults boolForKey:@"CatTV.softwareDecode"];
        [options setPlayerOptionIntValue:software ? 0 : 1 forKey:@"videotoolbox"];
        [options setPlayerOptionValue:@"fcc-i420" forKey:@"overlay-format"];
        [options setFormatOptionIntValue:15000000 forKey:@"rw_timeout"];
        if (!url.isFileURL) {
            [options setFormatOptionValue:@"http,https,tcp,tls,crypto,httpproxy" forKey:@"protocol_whitelist"];
        }
        _ijkSurface = [[CTVIJKSurface alloc] initWithFrame:_surface.bounds];
        _ijk = [[IJKFFMoviePlayerController alloc] initWithMoreContent:url withOptions:options withGLView:_ijkSurface];
        if (!_ijk) return NO;
        _ijk.shouldAutoplay = YES;
        [_ijk setPauseInBackground:NO];
        _ijk.view.frame = _surface.bounds;
        _ijk.view.autoresizingMask = UIViewAutoresizingFlexibleWidth | UIViewAutoresizingFlexibleHeight;
        [_surface addSubview:_ijk.view];
        [NSNotificationCenter.defaultCenter addObserver:self selector:@selector(ijkFinished:)
            name:IJKMPMoviePlayerPlaybackDidFinishNotification object:_ijk];
        [_ijk prepareToPlay];
    } else if ([_name isEqualToString:@"VLC"]) {
        _vlc = [[VLCMediaPlayer alloc] initWithOptions:@[@"--stats"]];
        if (!_vlc) return NO;
        _vlc.drawable = _surface;
        _vlc.media = [VLCMedia mediaWithURL:url];
        [_vlc play];
    } else if ([_name isEqualToString:@"mpv"]) {
        if (![self openMPV:url]) { [self close]; return NO; }
    } else return NO;
    self.sizing = _sizing;
    return YES;
}

- (void)ijkFinished:(NSNotification *)note {
    if (!NSThread.isMainThread) {
        dispatch_async(dispatch_get_main_queue(), ^{ [self ijkFinished:note]; });
        return;
    }
    if (_closed || note.object != _ijk) return;
    NSInteger reason = [note.userInfo[IJKMPMoviePlayerPlaybackDidFinishReasonUserInfoKey] integerValue];
    _failed = reason == IJKMPMovieFinishReasonPlaybackError;
    _ended = reason == IJKMPMovieFinishReasonPlaybackEnded;
}

- (BOOL)openMPV:(NSURL *)url {
    _mpv = mpv_create();
    if (!_mpv) return NO;
    mpv_set_option_string(_mpv, "config", "no");
    mpv_set_option_string(_mpv, "load-scripts", "no");
    mpv_set_option_string(_mpv, "ytdl", "no");
    mpv_set_option_string(_mpv, "sub-auto", "no");
    mpv_set_option_string(_mpv, "audio-file-auto", "no");
    mpv_set_option_string(_mpv, "terminal", "no");
    mpv_set_option_string(_mpv, "vo", "libmpv");
    mpv_set_option_string(_mpv, "keepaspect", "no");
    NSUserDefaults *defaults = NSUserDefaults.standardUserDefaults;
    BOOL software = [defaults boolForKey:@"CatTV.softwareDecode"];
    mpv_set_option_string(_mpv, "hwdec", software ? "no" : "videotoolbox-copy");
    NSInteger forward = [defaults integerForKey:@"CatTV.mpvCacheMB"];
    NSInteger back = [defaults integerForKey:@"CatTV.mpvBackMB"];
    if ([@[@32, @64, @100, @150, @256] containsObject:@(forward)]) {
        NSString *amount = [NSString stringWithFormat:@"%ldMiB", (long)forward];
        mpv_set_option_string(_mpv, "cache", "yes");
        mpv_set_option_string(_mpv, "demuxer-max-bytes", amount.UTF8String);
    }
    if ([@[@8, @16, @32, @64, @100] containsObject:@(back)]) {
        NSString *amount = [NSString stringWithFormat:@"%ldMiB", (long)back];
        mpv_set_option_string(_mpv, "demuxer-max-back-bytes", amount.UTF8String);
    }
    if ([defaults objectForKey:@"CatTV.mpvDrop"]) {
        mpv_set_option_string(_mpv, "framedrop", [defaults boolForKey:@"CatTV.mpvDrop"] ? "vo" : "no");
    }
    mpv_set_option_string(_mpv, "network-timeout", "15");
    if (mpv_initialize(_mpv) < 0) return NO;
    mpv_render_param options[] = {
        {MPV_RENDER_PARAM_API_TYPE, (void *)MPV_RENDER_API_TYPE_SW},
        {MPV_RENDER_PARAM_INVALID, NULL}
    };
    if (mpv_render_context_create(&_renderer, _mpv, options) < 0) return NO;
    _renderQueue = dispatch_queue_create("com.cattv.ios.mpv.render", DISPATCH_QUEUE_SERIAL);
    _slot = [CTVFrameSlot new];
    CTVFrameSlot *slot = _slot;
    mpv_render_context *renderer = _renderer;
    _frames = dispatch_source_create(DISPATCH_SOURCE_TYPE_DATA_ADD, 0, 0, _renderQueue);
    _display = dispatch_source_create(DISPATCH_SOURCE_TYPE_DATA_ADD, 0, 0, dispatch_get_main_queue());
    dispatch_source_t display = _display;
    __weak typeof(self) weakSelf = self;
    dispatch_source_set_event_handler(display, ^{
        CTVEngine *owner = weakSelf;
        if (!owner || owner->_closed || owner->_slot != slot) return;
        BOOL advanced = NO;
        id image = [slot take:&advanced];
        if (!image) return;
        [CATransaction begin];
        [CATransaction setDisableActions:YES];
        owner.surface.layer.contents = image;
        [CATransaction commit];
        if (advanced) owner.frameSerial++;
    });
    dispatch_source_set_event_handler(_frames, ^{
        @autoreleasepool {
            if (slot.closed) return;
            if (!(mpv_render_context_update(renderer) & MPV_RENDER_UPDATE_FRAME)) return;
            mpv_render_frame_info info = {0};
            mpv_render_param param = {MPV_RENDER_PARAM_NEXT_FRAME_INFO, &info};
            BOOL known = mpv_render_context_get_info(renderer, param) >= 0;
            CGSize size = slot.dimensions;
            BOOL advanced = known ? ((info.flags & MPV_RENDER_FRAME_INFO_PRESENT) &&
                !(info.flags & (MPV_RENDER_FRAME_INFO_REDRAW | MPV_RENDER_FRAME_INFO_REPEAT))) :
                (size.width > 0 && size.height > 0);
            // The first poll can lag behind the update callback. Consume the
            // request even while the video dimensions have not arrived.
            int width = size.width > 0 ? (int)size.width : 640;
            int height = size.height > 0 ? (int)size.height : 360;
            CGImageRef frame = CTVRender(renderer, width, height);
            if (!frame) return;
            if (!slot.closed && (!known || (info.flags & MPV_RENDER_FRAME_INFO_PRESENT))) {
                [slot publish:frame advanced:advanced];
                dispatch_source_merge_data(display, 1);
            }
            CGImageRelease(frame);
        }
    });
    dispatch_resume(display);
    dispatch_resume(_frames);
    mpv_render_context_set_update_callback(_renderer, CTVFrameChanged, (__bridge void *)_frames);
    NSString *path = url.isFileURL ? url.path : url.absoluteString;
    const char *command[] = {"loadfile", path.UTF8String, "replace", NULL};
    return mpv_command_async(_mpv, 1, command) >= 0;
}

- (void)updateRenderSize {
    int64_t w = 0, h = 0;
    if (mpv_get_property(_mpv, "dwidth", MPV_FORMAT_INT64, &w) < 0 ||
        mpv_get_property(_mpv, "dheight", MPV_FORMAT_INT64, &h) < 0 ||
        w <= 0 || h <= 0 || w > 32768 || h > 32768) return;
    double ratio = MIN(1.0, MIN(1920.0 / MAX(w,h), 1080.0 / MIN(w,h)));
    int width = MAX(2, (int)(w * ratio) & ~1);
    int height = MAX(2, (int)(h * ratio) & ~1);
    _slot.dimensions = CGSizeMake(width, height);
}

- (NSArray<NSNumber *> *)trackIDs:(BOOL)subtitle {
    if (_closed || !_loaded) return @[];
    NSMutableArray<NSNumber *> *result = [NSMutableArray array];
    if (_vlc) {
        NSArray *ids = subtitle ? _vlc.videoSubTitlesIndexes : _vlc.audioTrackIndexes;
        for (NSNumber *identifier in ids) {
            if ([identifier isKindOfClass:NSNumber.class] && identifier.integerValue >= 0) [result addObject:identifier];
        }
    } else if (_mpv) {
        int64_t count = 0;
        if (mpv_get_property(_mpv, "track-list/count", MPV_FORMAT_INT64, &count) < 0) return @[];
        for (int i = 0; i < MIN(count, 128); ++i) {
            NSString *path = [NSString stringWithFormat:@"track-list/%d", i];
            char *type = mpv_get_property_string(_mpv, [path stringByAppendingString:@"/type"].UTF8String);
            if (!type) continue;
            BOOL wanted = strcmp(type, subtitle ? "sub" : "audio") == 0;
            mpv_free(type);
            int64_t track = 0;
            if (wanted && mpv_get_property(_mpv, [path stringByAppendingString:@"/id"].UTF8String, MPV_FORMAT_INT64, &track) >= 0)
                [result addObject:@(track)];
        }
    }
    return result;
}

- (NSInteger)selectedTrack:(BOOL)subtitle {
    if (_closed) return -1;
    if (_vlc) return subtitle ? _vlc.currentVideoSubTitleIndex : _vlc.currentAudioTrackIndex;
    int64_t track = -1;
    if (_mpv && mpv_get_property(_mpv, subtitle ? "sid" : "aid", MPV_FORMAT_INT64, &track) >= 0) return track;
    return -1;
}

- (BOOL)chooseTrack:(NSInteger)identifier subtitle:(BOOL)subtitle {
    if (_closed || (!(subtitle && identifier == -1) && ![[self trackIDs:subtitle] containsObject:@(identifier)])) return NO;
    if (_vlc) {
        if (subtitle) _vlc.currentVideoSubTitleIndex = (int)identifier;
        else _vlc.currentAudioTrackIndex = (int)identifier;
        return YES;
    }
    if (!_mpv) return NO;
    NSString *selection = identifier == -1 ? @"no" : @(identifier).stringValue;
    return mpv_set_property_string(_mpv, subtitle ? "sid" : "aid", selection.UTF8String) >= 0;
}

- (BOOL)mediaLoaded { return _loaded; }

- (NSDictionary<NSString *, NSString *> *)metrics {
    if (_closed) return @{};
    NSMutableDictionary *values = [NSMutableDictionary dictionary];
    if (_mpv) {
        NSDictionary *names = @{@"video-format":@"视频编码", @"audio-codec-name":@"音频编码", @"hwdec-current":@"实际硬解"};
        NSSet *allowed = [NSSet setWithArray:@[@"h264",@"h265",@"hevc",@"av1",@"vp9",@"vp8",@"mpeg2video",@"mpeg4",
                                              @"aac",@"aac_latm",@"mp3",@"opus",@"flac",@"ac3",@"eac3",@"dts",@"vorbis",
                                              @"videotoolbox",@"videotoolbox-copy",@"no"]];
        for (NSString *property in names) {
            char *raw = mpv_get_property_string(_mpv, property.UTF8String);
            if (!raw) continue;
            NSString *value = [NSString stringWithUTF8String:raw];
            mpv_free(raw);
            if (value && [allowed containsObject:value]) values[names[property]] = value;
        }
        int64_t number;
        NSDictionary *counters = @{@"frame-drop-count":@"掉帧", @"dwidth":@"视频宽", @"dheight":@"视频高"};
        for (NSString *property in counters) {
            if (mpv_get_property(_mpv, property.UTF8String, MPV_FORMAT_INT64, &number) >= 0)
                values[counters[property]] = @(number).stringValue;
        }
        double fps = 0;
        if (mpv_get_property(_mpv, "estimated-vf-fps", MPV_FORMAT_DOUBLE, &fps) >= 0 && isfinite(fps))
            values[@"帧率"] = [NSString stringWithFormat:@"%.2f", fps];
    } else if (_vlc) {
        values[@"掉帧"] = @(_vlc.media.statistics.lostPictures).stringValue;
        values[@"已显示帧"] = @(_vlc.media.statistics.displayedPictures).stringValue;
        values[@"已播放音频缓冲"] = @(_vlc.media.statistics.playedAudioBuffers).stringValue;
    } else if (_ijk) {
        values[@"已显示帧"] = @(_ijkSurface.displayedCount).stringValue;
        if (_ijkSurface.displayedVideo) {
            values[@"实际硬解"] = [_ijk isVideoToolboxOpen] ? @"videotoolbox" : @"no";
            CGFloat fps = _ijkSurface.fps;
            if (isfinite(fps) && fps > 0) values[@"帧率"] = [NSString stringWithFormat:@"%.2f", (double)fps];
        }
    }
    return values;
}

- (void)poll {
    if (_closed) return;
    if (_ijk) {
        _playing = _ijk.isPlaying && !(_ijk.loadState & IJKMPMovieLoadStateStalled);
        _position = _ijk.currentPlaybackTime;
        _duration = _ijk.duration;
        _videoOutput = _ijkSurface.displayedVideo;
        _frameSerial = _ijkSurface.displayedCount;
        _loaded = _ijk.isPreparedToPlay;
    } else if (_vlc) {
        _playing = _vlc.isPlaying;
        _position = _vlc.time.intValue / 1000.0;
        _duration = _vlc.media.length.intValue / 1000.0;
        _failed = _failed || _vlc.state == VLCMediaPlayerStateError;
        _ended = _ended || _vlc.state == VLCMediaPlayerStateEnded;
        _frameSerial = _vlc.media.statistics.displayedPictures;
        _videoOutput = _frameSerial > 0 && _vlc.drawable == _surface && _surface.window &&
            !_surface.hidden && !CGRectIsEmpty(_surface.bounds);
        _loaded = _loaded || _playing || _vlc.state == VLCMediaPlayerStatePaused || _videoOutput;
        if (!CGSizeEqualToSize(_lastSize, _surface.bounds.size) || !CGSizeEqualToSize(_lastVideo, _vlc.videoSize)) {
            self.sizing = _sizing;
        }
    } else if (_mpv) {
        for (int i = 0; i < 100; i++) {
            mpv_event *event = mpv_wait_event(_mpv, 0);
            if (!event || event->event_id == MPV_EVENT_NONE) break;
            if (event->event_id == MPV_EVENT_COMMAND_REPLY && event->reply_userdata == 1 && event->error < 0) _failed = YES;
            if (event->event_id == MPV_EVENT_SHUTDOWN && !_ended) _failed = YES;
            if (event->event_id == MPV_EVENT_FILE_LOADED) _loaded = YES;
            if (event->event_id == MPV_EVENT_VIDEO_RECONFIG) [self updateRenderSize];
            if (event->event_id == MPV_EVENT_END_FILE && event->data) {
                mpv_event_end_file *end = event->data;
                if (end->reason == MPV_END_FILE_REASON_ERROR) _failed = YES;
                if (end->reason == MPV_END_FILE_REASON_EOF) _ended = YES;
            }
        }
        double value;
        if (mpv_get_property(_mpv, "time-pos", MPV_FORMAT_DOUBLE, &value) >= 0) _position = value;
        if (mpv_get_property(_mpv, "duration", MPV_FORMAT_DOUBLE, &value) >= 0) _duration = value;
        int paused = 0, buffering = 0;
        mpv_get_property(_mpv, "pause", MPV_FORMAT_FLAG, &paused);
        mpv_get_property(_mpv, "paused-for-cache", MPV_FORMAT_FLAG, &buffering);
        if (_loaded && _slot.dimensions.width == 0) [self updateRenderSize];
        _videoOutput = _frameSerial > 0 && _slot.dimensions.width > 0 && _surface.layer.contents &&
            _surface.window && !_surface.hidden && !CGRectIsEmpty(_surface.bounds);
        _playing = _loaded && !paused && !buffering && !_ended;
    }
    if (_paused || _failed || _ended) _playing = NO;
    if (!isfinite(_position) || _position < 0) _position = 0;
    if (!isfinite(_duration) || _duration < 0) _duration = 0;
    if (_loaded && !_appliedRate) {
        _appliedRate = YES;
        self.speed = _speed;
        self.volume = _volume;
        if (_paused) [self pause];
    }
}

- (UIImage *)displayedFrame {
    if (_mpv && _videoOutput && _surface.layer.contents) {
        return [UIImage imageWithCGImage:(__bridge CGImageRef)_surface.layer.contents];
    }
    return [_ijkSurface snapshot];
}

- (void)resume {
    _paused = NO;
    [_ijk play];
    [_vlc play];
    if (_mpv) mpv_set_property_string(_mpv, "pause", "no");
}

- (void)pause {
    _paused = YES;
    [_ijk pause];
    [_vlc pause];
    if (_mpv) mpv_set_property_string(_mpv, "pause", "yes");
}

- (void)seekTo:(double)seconds {
    if (!isfinite(seconds) || seconds < 0) return;
    if (_ijk) _ijk.currentPlaybackTime = seconds;
    if (_vlc) _vlc.time = [VLCTime timeWithInt:(int)MIN(INT_MAX, seconds * 1000.0)];
    if (_mpv) {
        NSString *time = [NSString stringWithFormat:@"%.3f", seconds];
        const char *command[] = {"seek", time.UTF8String, "absolute+exact", NULL};
        mpv_command_async(_mpv, 0, command);
    }
}

- (void)setSpeed:(float)value {
    _speed = value;
    if (!_loaded) return;
    _ijk.playbackRate = value;
    _vlc.rate = value;
    double speed = value;
    if (_mpv) mpv_set_property(_mpv, "speed", MPV_FORMAT_DOUBLE, &speed);
}

- (void)setVolume:(float)value {
    _volume = MIN(1, MAX(0, value));
    if (!_loaded) return;
    _ijk.playbackVolume = _volume;
    _vlc.audio.volume = (int)roundf(_volume * 100);
    double volume = _volume * 100;
    if (_mpv) mpv_set_property(_mpv, "volume", MPV_FORMAT_DOUBLE, &volume);
}

- (void)setSizing:(NSInteger)sizing {
    _sizing = sizing;
    _ijk.scalingMode = sizing == 1 ? IJKMPMovieScalingModeFill :
        (sizing == 2 ? IJKMPMovieScalingModeAspectFill : IJKMPMovieScalingModeAspectFit);
    if (_vlc) {
        _lastSize = _surface.bounds.size;
        _lastVideo = _vlc.videoSize;
        if (_lastSize.width > 0 && _lastSize.height > 0) {
            NSString *ratio = [NSString stringWithFormat:@"%.0f:%.0f", _lastSize.width, _lastSize.height];
            _vlc.videoAspectRatio = sizing == 1 ? (char *)ratio.UTF8String : NULL;
            _vlc.scaleFactor = sizing == 2 && _lastVideo.width > 0 && _lastVideo.height > 0 ?
                MAX(_lastSize.width/_lastVideo.width, _lastSize.height/_lastVideo.height) : 0;
        }
    }
    if (_mpv) _surface.layer.contentsGravity = sizing == 1 ? kCAGravityResize :
        (sizing == 2 ? kCAGravityResizeAspectFill : kCAGravityResizeAspect);
}

- (void)close {
    if (_closed) return;
    _closed = YES;
    _playing = NO;
    _videoOutput = NO;
    _loaded = NO;
    _surface.hidden = YES;
    [NSNotificationCenter.defaultCenter removeObserver:self];
    [_surface removeFromSuperview];
    [_ijkSurface invalidate];
    [_ijk shutdown];
    _ijkSurface = nil;
    _ijk = nil;
    [_vlc stop];
    _vlc.drawable = nil;
    _vlc = nil;
    if (_mpv) {
        mpv_handle *mpv = _mpv;
        mpv_render_context *renderer = _renderer;
        dispatch_source_t frames = _frames;
        dispatch_source_t display = _display;
        _slot.closed = YES;
        _slot = nil;
        _display = nil;
        _mpv = NULL;
        _renderer = NULL;
        _frames = nil;
        _surface.layer.contents = nil;
        if (display) dispatch_source_cancel(display);
        dispatch_async(_renderQueue ?: dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
            if (renderer) {
                mpv_render_context_set_update_callback(renderer, NULL, NULL);
                mpv_render_context_free(renderer);
            }
            // The C callback owns a non-retained pointer. Keep its source
            // alive until the renderer has been detached and destroyed.
            if (frames) dispatch_source_cancel(frames);
            mpv_terminate_destroy(mpv);
        });
    }
}

- (void)dealloc { [self close]; }
@end

#import <UIKit/UIKit.h>

NS_ASSUME_NONNULL_BEGIN
@interface CTVEngine : NSObject
- (instancetype)initWithName:(NSString *)name NS_SWIFT_NAME(init(name:));
- (BOOL)openURL:(NSURL *)url NS_SWIFT_NAME(open(_:));
- (void)poll;
- (void)resume;
- (void)pause;
- (void)seekTo:(double)seconds NS_SWIFT_NAME(seek(_:));
- (void)close;
@property(nonatomic, readonly) UIView *surface;
@property(nonatomic, readonly) BOOL playing;
@property(nonatomic, readonly) BOOL failed;
@property(nonatomic, readonly) BOOL ended;
@property(nonatomic, readonly) BOOL videoOutput;
@property(nonatomic, readonly) NSInteger frameSerial;
@property(nonatomic, readonly) BOOL mediaLoaded;
@property(nonatomic, readonly) NSDictionary<NSString *, NSString *> *metrics;
@property(nonatomic, readonly, nullable) UIImage *displayedFrame;
@property(nonatomic, readonly) double position;
@property(nonatomic, readonly) double duration;
@property(nonatomic) float speed;
@property(nonatomic) float volume;
@property(nonatomic) NSInteger sizing;
@end
NS_ASSUME_NONNULL_END

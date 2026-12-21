#import <UIKit/UIKit.h>
#import <CoreVideo/CoreVideo.h>
#import <IJKMediaFramework/IJKSDLGLViewProtocol.h>

@interface CTVIJKSurface : UIView <IJKSDLGLViewProtocol>
@property(nonatomic, readonly) BOOL displayedVideo;
- (void)invalidate;
@end

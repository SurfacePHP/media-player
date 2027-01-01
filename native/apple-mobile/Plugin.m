#import "SurfaceApplePlugin.h"
#import <AVFoundation/AVFoundation.h>
#import <AVKit/AVKit.h>
#import <limits.h>
#import <math.h>

static AVPlayer *player;
static AVPlayerViewController *screen;
static BOOL ownsAudioSession;

static void closeScreen(AVPlayerViewController *controller) {
    controller.player = nil;
    if (controller.presentingViewController && !controller.isBeingDismissed)
        [controller dismissViewControllerAnimated:NO completion:nil];
}

static void stopPlayback(void) {
    AVPlayer *old = player;
    AVPlayerViewController *controller = screen;
    BOOL deactivate = ownsAudioSession;
    player = nil;
    screen = nil;
    ownsAudioSession = NO;
    @try { [old pause]; }
    @catch (NSException *exception) {}
    @try { [old replaceCurrentItemWithPlayerItem:nil]; }
    @catch (NSException *exception) {}
    @try { closeScreen(controller); }
    @catch (NSException *exception) {}
    if (deactivate) {
        @try {
            [AVAudioSession.sharedInstance setActive:NO
                withOptions:AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation error:NULL];
        } @catch (NSException *exception) {}
    }
}

@interface SurfacePlayerLifetime : NSObject
@end
@implementation SurfacePlayerLifetime
+ (void)terminate:(NSNotification *)note { stopPlayback(); }
@end

static BOOL playbackBoolean(id value) {
    return [value isKindOfClass:NSNumber.class] &&
        CFGetTypeID((__bridge CFTypeRef)value) == CFBooleanGetTypeID();
}

static NSString *startPlayback(NSDictionary *args) {
    NSString *source = args[@"url"];
    if (![source isKindOfClass:NSString.class] || ![source hasPrefix:@"https://"] ||
        [source lengthOfBytesUsingEncoding:NSUTF8StringEncoding] > 4096 ||
        [source rangeOfCharacterFromSet:NSCharacterSet.whitespaceAndNewlineCharacterSet].location != NSNotFound ||
        [source rangeOfCharacterFromSet:NSCharacterSet.controlCharacterSet].location != NSNotFound ||
        [source containsString:@"\\"] || !playbackBoolean(args[@"video"])) return @"invalid_media";
    NSURL *url = [NSURL URLWithString:source];
    if (!url.host.length || url.user || url.password ||
        (url.port && (url.port.integerValue <= 0 || url.port.integerValue > 65535))) return @"invalid_media";
    BOOL video = [args[@"video"] boolValue];
    BOOL present = video && !screen.presentingViewController;
    UIViewController *host = present ? surface_apple_presenter() : nil;
    if (video && (UIApplication.sharedApplication.applicationState != UIApplicationStateActive ||
                  screen.isBeingDismissed || (present && (!host.view.window || host.presentedViewController))))
        return @"no_presenter";
    AVPlayerItem *item = [AVPlayerItem playerItemWithURL:url];
    if (!item) return @"invalid_media";
    if (!ownsAudioSession) {
        AVAudioSession *audio = AVAudioSession.sharedInstance;
        if (![audio setCategory:AVAudioSessionCategoryPlayback error:NULL] || ![audio setActive:YES error:NULL])
            return @"audio_session_unavailable";
        ownsAudioSession = YES;
    }
    static BOOL observing;
    if (!observing) {
        [NSNotificationCenter.defaultCenter addObserver:SurfacePlayerLifetime.class selector:@selector(terminate:)
            name:UIApplicationWillTerminateNotification object:nil];
        observing = YES;
    }
    AVPlayer *next = player ?: [AVPlayer new];
    if (!next) { stopPlayback(); return @"playback_unavailable"; }
    if (present) {
        AVPlayerViewController *controller = [AVPlayerViewController new];
        controller.allowsPictureInPicturePlayback = YES;
        controller.canStartPictureInPictureAutomaticallyFromInline = YES;
        controller.player = next;
        BOOL attached = NO;
        @try {
            [host presentViewController:controller animated:YES completion:nil];
            attached = controller.presentingViewController != nil;
        } @catch (NSException *exception) {}
        if (!attached) {
            closeScreen(controller);
            // A rejected video replacement must not interrupt existing audio.
            if (!player) stopPlayback();
            return @"no_presenter";
        }
        closeScreen(screen);
        screen = controller;
    } else if (!video && screen) {
        closeScreen(screen);
        screen = nil;
    }
    player = next;
    [player replaceCurrentItemWithPlayerItem:item];
    [player play];
    return nil;
}

SURFACE_APPLE_PLUGIN(media_player, ^(NSString *op, NSDictionary *args, SurfaceCompletion done) {
    if ([op isEqual:@"play"]) {
        NSString *error;
        @try { error = startPlayback(args); }
        @catch (NSException *exception) { stopPlayback(); error = @"playback_unavailable"; }
        done(error ? nil : @YES, error);
        return;
    } else if ([op isEqual:@"stop"]) {
        stopPlayback();
    } else if ([op isEqual:@"status"]) {
        if (!player) { done(NSNull.null, nil); return; }
        double ms = CMTimeGetSeconds(player.currentTime) * 1000;
        BOOL playing = player.timeControlStatus == AVPlayerTimeControlStatusPlaying;
        BOOL failed = player.currentItem.status == AVPlayerItemStatusFailed;
        done(@{@"playing":@(playing),
               @"milliseconds":@(isfinite(ms) && ms >= 0 && ms < (double)LLONG_MAX ? llround(ms) : 0),
               @"failed":@(failed)}, nil);
        return;
    } else if (!player) { done(nil, @"playback_unavailable"); return; }
    else if ([op isEqual:@"pause"]) [player pause];
    else if ([op isEqual:@"resume"]) [player play];
    else if ([op isEqual:@"seek"]) {
        NSNumber *value = args[@"milliseconds"];
        if (![value isKindOfClass:NSNumber.class] || playbackBoolean(value) || value.longLongValue < 0 ||
            ![value isEqualToNumber:@(value.longLongValue)]) { done(nil, @"invalid_operation"); return; }
        [player seekToTime:CMTimeMake(value.longLongValue, 1000)];
    } else { done(nil, @"invalid_operation"); return; }
    done(@YES, nil);
})

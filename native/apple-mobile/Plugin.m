#import "SurfaceApplePlugin.h"
#import <AVFoundation/AVFoundation.h>
#import <AVKit/AVKit.h>
#import <math.h>

static AVPlayer *player;
static AVPlayerViewController *screen;

static void stopPlayback(void) {
    [player pause];
    [player replaceCurrentItemWithPlayerItem:nil];
    player = nil;
    screen.player = nil;
    if (screen.presentingViewController) [screen dismissViewControllerAnimated:NO completion:nil];
    screen = nil;
    [AVAudioSession.sharedInstance setActive:NO
        withOptions:AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation error:NULL];
}

SURFACE_APPLE_PLUGIN(media_player, ^(NSString *op, NSDictionary *args, SurfaceCompletion done) {
    if ([op isEqualToString:@"play"]) {
        NSString *source = args[@"url"];
        if (![source isKindOfClass:NSString.class] || source.length > 4096 ||
            ![args[@"video"] isKindOfClass:NSNumber.class]) { done(nil, @"invalid_media"); return; }
        NSURL *url = [NSURL URLWithString:source];
        if (![url.scheme isEqualToString:@"https"] || !url.host.length || url.user || url.password) {
            done(nil, @"invalid_media"); return;
        }
        BOOL video = [args[@"video"] boolValue];
        UIViewController *host = video ? surface_apple_presenter() : nil;
        if (video && !screen.presentingViewController && !host.view.window) { done(nil, @"no_presenter"); return; }
        AVAudioSession *audio = AVAudioSession.sharedInstance;
        if (![audio setCategory:AVAudioSessionCategoryPlayback error:NULL] || ![audio setActive:YES error:NULL]) {
            done(nil, @"audio_session_unavailable"); return;
        }
        if (!player) player = [AVPlayer new];
        [player replaceCurrentItemWithPlayerItem:[AVPlayerItem playerItemWithURL:url]];
        if (video && !screen.presentingViewController) {
            screen = [AVPlayerViewController new];
            screen.allowsPictureInPicturePlayback = YES;
            screen.canStartPictureInPictureAutomaticallyFromInline = YES;
            screen.player = player;
            [host presentViewController:screen animated:YES completion:nil];
        } else if (!video && screen) {
            screen.player = nil;
            [screen dismissViewControllerAnimated:YES completion:nil];
            screen = nil;
        }
        [player play];
    } else if ([op isEqualToString:@"stop"]) {
        if (player) stopPlayback();
    } else if ([op isEqualToString:@"status"]) {
        if (!player) { done(NSNull.null, nil); return; }
        double seconds = CMTimeGetSeconds(player.currentTime);
        done(@{@"playing":@(player.timeControlStatus == AVPlayerTimeControlStatusPlaying),
               @"milliseconds":@(isfinite(seconds) && seconds >= 0 ? llround(seconds * 1000) : 0),
               @"failed":@(player.currentItem.status == AVPlayerItemStatusFailed)}, nil);
        return;
    } else if (!player) { done(nil, @"playback_unavailable"); return; }
    else if ([op isEqualToString:@"pause"]) [player pause];
    else if ([op isEqualToString:@"resume"]) [player play];
    else if ([op isEqualToString:@"seek"] && [args[@"milliseconds"] isKindOfClass:NSNumber.class] &&
             [args[@"milliseconds"] longLongValue] >= 0) {
        [player seekToTime:CMTimeMake([args[@"milliseconds"] longLongValue], 1000)];
    } else { done(nil, @"invalid_operation"); return; }
    done(@YES, nil);
})

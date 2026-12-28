#import "../Server.h"

int main(void) {
    @autoreleasepool {
        NSCAssert([RVTime(3605) isEqual:@"1:00:05"], @"clock");
        NSCAssert([RVPartPath(@"/file%3Ffmt=4%3Fx") isEqual:@"/file?fmt=4%3Fx"], @"encoded Plex part");
        NSCAssert(!RVPartPath(@"//outside.test/path") && !RVWebURL(@"file:///etc/hosts"), @"URL boundary");
        NSCAssert([RVEscape(@"α &+") isEqual:@"%CE%B1%20%26%2B"], @"query encoding");
        NSURL *base = RVWebURL(@"http://example.test/tv/list.m3u");
        NSString *playlist = @"\uFEFF#EXTM3U\r\n#EXTINF:-1 group-title=\"Ελλάδα, HD\",ΕΡΤ 1\r\nlive.m3u8\r\nfile:///etc/hosts\n";
        NSArray *channels = RVPlaylist([playlist dataUsingEncoding:NSUTF8StringEncoding],base);
        NSCAssert(channels.count == 1 && [channels[0][@"title"] isEqual:@"ΕΡΤ 1"], @"channel name");
        NSCAssert([channels[0][@"stream"] isEqual:@"http://example.test/tv/live.m3u8"], @"relative playlist");
        NSArray *hls = RVPlaylist([@"#EXTM3U\n#EXT-X-TARGETDURATION:6\n0.ts\n1.ts" dataUsingEncoding:NSUTF8StringEncoding],base);
        NSCAssert(hls.count == 1 && [hls[0][@"stream"] isEqual:base.absoluteString], @"HLS is one channel");
        NSArray *invalid = RVPlaylist([@"<html>Login</html>" dataUsingEncoding:NSUTF8StringEncoding],base);
        NSCAssert(!invalid.count, @"Reject an HTML response to a playlist request");
        NSDictionary *ep = @{@"type":@"episode",@"ratingKey":@42,@"title":@"Pilot",@"grandparentTitle":@"Series",
            @"parentIndex":@1,@"index":@2,@"viewOffset":@1000,@"duration":@80000,@"summary":[NSNull null],
            @"Media":@[@{@"Part":@[@{@"key":@"/library/parts/3/file.mp4%3Ffmt=4"}]}]};
        NSDictionary *item = RVPlexItems(@{@"Metadata":@[ep]})[0];
        NSCAssert([item[@"position"] isEqual:@1] && [item[@"part"] hasSuffix:@"?fmt=4"], @"Plex item");
        NSCAssert([item[@"title"] rangeOfString:@"01×02"].location != NSNotFound, @"episode number");
        NSDictionary *series = RVMediaBrowserItems(@[@{@"Id":@"123",@"Name":@"Show",@"Type":@"Series",
            @"UserData":@{@"PlaybackPositionTicks":@120000000}}])[0];
        NSCAssert(RVFolder(series) && [series[@"position"] isEqual:@12], @"MediaBrowser item");
        RVServer *client = [[RVServer alloc] initWithSettings:@{@"type":@"Plex",@"base":@"http://example.test:32400",@"token":@"mock-secret"}];
        NSURL *video = [client stream:item session:@"test" transcode:YES];
        NSCAssert([video.path hasSuffix:@"start.m3u8"] && [video.query rangeOfString:@"segmentFormat=mpegts"].length, @"AVC HLS");
        NSCAssert([[client stream:channels[0] session:@"test" transcode:NO].absoluteString isEqual:channels[0][@"stream"]], @"no server token sent to IPTV");
        [client close];
        NSLog(@"Catalog checks passed");
    }
    return 0;
}

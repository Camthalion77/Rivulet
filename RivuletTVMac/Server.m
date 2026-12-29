// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
#import "Server.h"
#import <Security/Security.h>

static const char service[] = "org.rivulet.tv.mac";
static const char account[] = "sources";

// Store the whole configuration together, including playlist query strings.
static OSStatus findSettings(UInt32 *size, void **data, SecKeychainItemRef *item) {
    return SecKeychainFindGenericPassword(NULL,sizeof(service)-1,service,sizeof(account)-1,account,size,data,item);
}
NSDictionary *RVReadSettings(void) {
    UInt32 size = 0;
    void *bytes = NULL;
    if (findSettings(&size,&bytes,NULL) != errSecSuccess) return @{};
    NSData *data = [NSData dataWithBytes:bytes length:size];
    SecKeychainItemFreeContent(NULL,bytes);
    id obj = [NSJSONSerialization JSONObjectWithData:data options:0 error:NULL];
    return [obj isKindOfClass:[NSDictionary class]] ? obj : @{};
}

BOOL RVSaveSettings(NSDictionary *settings) {
    SecKeychainItemRef item = NULL;
    OSStatus status = findSettings(NULL,NULL,&item);
    NSData *data = [NSJSONSerialization dataWithJSONObject:settings options:0 error:NULL];
    if (status == errSecSuccess) {
        status = settings.count ? SecKeychainItemModifyAttributesAndData(item,NULL,(UInt32)data.length,data.bytes)
                                : SecKeychainItemDelete(item);
        CFRelease(item);
    } else if (status == errSecItemNotFound) {
        if (!settings.count) return YES;
        status = SecKeychainAddGenericPassword(NULL,sizeof(service)-1,service,sizeof(account)-1,account,
                                               (UInt32)data.length,data.bytes,NULL);
    }
    return status == errSecSuccess;
}

NSString *RVDevice(void) {
    NSUserDefaults *prefs = [NSUserDefaults standardUserDefaults];
    NSString *value = [prefs stringForKey:@"RVDeviceID"];
    if (!value) {
        value = [[NSUUID UUID] UUIDString];
        [prefs setObject:value forKey:@"RVDeviceID"];
    }
    return value;
}

static NSString *const fields = @"Overview,Genres,ParentId,MediaSources";
static const NSUInteger pageSize = 60;

@implementation RVServer {
    NSURLSession *_network;
}
- (instancetype)initWithSettings:(NSDictionary *)settings {
    if ((self = [super init])) {
        self.settings = settings;
        NSURLSessionConfiguration *c = [NSURLSessionConfiguration ephemeralSessionConfiguration];
        c.timeoutIntervalForRequest = 16;
        c.timeoutIntervalForResource = 35;
        c.HTTPMaximumConnectionsPerHost = 5;
        _network = [NSURLSession sessionWithConfiguration:c delegate:self delegateQueue:[NSOperationQueue mainQueue]];
    }
    return self;
}
- (void)close { [_network invalidateAndCancel]; _network = nil; }
- (BOOL)plex { return [self.settings[@"type"] isEqual:@"Plex"]; }

- (void)URLSession:(NSURLSession *)session task:(NSURLSessionTask *)task
 willPerformHTTPRedirection:(NSHTTPURLResponse *)response newRequest:(NSURLRequest *)request
 completionHandler:(void (^)(NSURLRequest *))completionHandler {
    NSURL *from = task.originalRequest.URL, *to = request.URL;
    BOOL same = [from.scheme isEqual:to.scheme] && [from.host.lowercaseString isEqual:to.host.lowercaseString]
        && (from.port == to.port || [from.port isEqual:to.port]);
    completionHandler(same && RVWebURL(to.absoluteString) ? request : nil);
}

- (NSDictionary *)headers:(NSString *)token {
    if (self.plex) {
        NSMutableDictionary *headers = [@{@"X-Plex-Client-Identifier":RVDevice(),@"X-Plex-Product":@"Rivulet TV",
            @"X-Plex-Platform":@"MacOSX",@"X-Plex-Device-Name":@"Rivulet TV for Mac",
            @"X-Plex-Version":@"0.1.1"} mutableCopy];
        if (token.length) headers[@"X-Plex-Token"] = token;
        return headers;
    }
    NSString *auth = [NSString stringWithFormat:@"MediaBrowser Client=\"Rivulet TV\", Device=\"Mac\", DeviceId=\"%@\", Version=\"0.1.1\"",RVDevice()];
    if (token.length) auth = [auth stringByAppendingFormat:@", Token=\"%@\"",token];
    return @{@"Authorization":auth};
}
- (NSURL *)url:(NSString *)path query:(NSDictionary *)query {
    if (!RVPartPath(path)) return nil;
    NSString *s = [self.settings[@"base"] stringByAppendingString:path];
    if (query.count) s = [s stringByAppendingFormat:@"%@%@",[s rangeOfString:@"?"].location == NSNotFound ? @"?" : @"&",RVQuery(query)];
    return RVWebURL(s);
}
- (void)request:(NSURL *)url headers:(NSDictionary *)headers post:(NSDictionary *)body json:(BOOL)json reply:(RVReply)reply {
    if (!url) { reply(nil,@"Έλεγξε τη διεύθυνση του διακομιστή."); return; }
    NSMutableURLRequest *req = [NSMutableURLRequest requestWithURL:url];
    req.allHTTPHeaderFields = headers;
    if (json) [req setValue:@"application/json" forHTTPHeaderField:@"Accept"];
    if (body) {
        req.HTTPMethod = @"POST";
        if (body.count) {
            req.HTTPBody = [NSJSONSerialization dataWithJSONObject:body options:0 error:NULL];
            [req setValue:@"application/json" forHTTPHeaderField:@"Content-Type"];
        }
    }
    [[_network dataTaskWithRequest:req completionHandler:^(NSData *data, NSURLResponse *response, NSError *error) {
        if (!self->_network) return;
        NSInteger code = [(NSHTTPURLResponse *)response statusCode];
        if (error || code < 200 || code >= 300) {
            NSString *message = error ? @"Αποτυχία σύνδεσης. Έλεγξε τη διεύθυνση, το δίκτυο και το πιστοποιητικό."
                                      : [NSString stringWithFormat:@"Ο διακομιστής απάντησε με HTTP %ld.",(long)code];
            if (code == 401 || code == 403) message = @"Η πρόσβαση απορρίφθηκε. Έλεγξε τα στοιχεία σύνδεσης.";
            reply(nil,message); return;
        }
        id obj = json && data.length ? [NSJSONSerialization JSONObjectWithData:data options:0 error:NULL] : data;
        if (json && ![obj isKindOfClass:[NSDictionary class]] && ![obj isKindOfClass:[NSArray class]]) {
            reply(nil,@"Μη αναμενόμενη απάντηση διακομιστή."); return;
        }
        reply(obj,nil);
    }] resume];
}
- (void)get:(NSString *)path query:(NSDictionary *)query reply:(RVReply)reply {
    [self request:[self url:path query:query] headers:[self headers:self.settings[@"token"]] post:nil json:YES reply:^(id obj,NSString *error) {
        if (self.plex && obj) {
            id container = [obj isKindOfClass:[NSDictionary class]] ? obj[@"MediaContainer"] : nil;
            if (![container isKindOfClass:[NSDictionary class]]) { reply(nil,@"Η διεύθυνση δεν αντιστοιχεί σε Plex Media Server."); return; }
            obj = container;
        }
        reply(obj,error);
    }];
}

- (void)pin:(NSString *)pin reply:(RVReply)reply {
    NSString *s = @"https://plex.tv/api/v2/pins";
    if (pin) s = [s stringByAppendingFormat:@"/%@",RVEscape(pin)];
    [self request:RVWebURL(s) headers:[self headers:nil] post:pin ? nil : @{} json:YES reply:reply];
}

- (void)serversForToken:(NSString *)token reply:(RVReply)reply {
    [self request:RVWebURL(@"https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=0")
          headers:[self headers:token] post:nil json:YES reply:^(id devices,NSString *error) {
        NSMutableArray *options = [NSMutableArray array];
        if ([devices isKindOfClass:[NSArray class]]) for (NSDictionary *server in devices) {
            if (![server isKindOfClass:[NSDictionary class]] || ![[RVString(server[@"provides"]) componentsSeparatedByString:@","] containsObject:@"server"]) continue;
            NSString *access = RVString(server[@"accessToken"]);
            if (!access.length || ![server[@"connections"] isKindOfClass:[NSArray class]]) continue;
            for (NSDictionary *connection in server[@"connections"]) {
                NSURL *url = RVWebURL(connection[@"uri"]);
                if (!url || ![url.scheme.lowercaseString isEqual:@"https"] || [connection[@"relay"] boolValue]) continue;
                NSString *label = [NSString stringWithFormat:@"%@  ·  %@",RVString(server[@"name"]),
                    [connection[@"local"] boolValue] ? @"Τοπικό δίκτυο" : @"Απομακρυσμένη σύνδεση"];
                [options addObject:@{@"title":label,@"meta":url.host,@"kind":@"server",@"base":url.absoluteString,@"token":access}];
            }
        }
        reply(options,options.count ? nil : error ?: @"Δεν βρέθηκε Plex με HTTPS. Δοκίμασε χειροκίνητη σύνδεση.");
    }];
}
- (void)login:(NSString *)username password:(NSString *)password reply:(RVReply)reply {
    [self request:[self url:@"/Users/AuthenticateByName" query:nil] headers:[self headers:nil]
             post:@{@"Username":username,@"Pw":password} json:YES reply:^(id result,NSString *error) {
        if (![result isKindOfClass:[NSDictionary class]] || ![result[@"User"] isKindOfClass:[NSDictionary class]] ||
            !RVString(result[@"AccessToken"]).length || !RVString(result[@"User"][@"Id"]).length) {
            reply(nil,error ?: @"Η σύνδεση δεν ολοκληρώθηκε."); return;
        }
        reply(@{@"token":result[@"AccessToken"],@"user":result[@"User"][@"Id"]},nil);
    }];
}
- (NSString *)userPath:(NSString *)tail {
    return [NSString stringWithFormat:@"/Users/%@/%@",RVEscape(self.settings[@"user"]),tail];
}

- (void)home:(RVReply)reply {
    NSString *sections = self.plex ? @"/library/sections" : [self userPath:@"Views"];
    [self get:sections query:nil reply:^(id response,NSString *error) {
        if (error || ![response isKindOfClass:[NSDictionary class]]) { reply(nil,error ?: @"Δεν βρέθηκαν βιβλιοθήκες."); return; }
        NSArray *list = response[self.plex ? @"Directory" : @"Items"];
        NSMutableArray *libraries = [NSMutableArray array];
        if ([list isKindOfClass:[NSArray class]]) for (NSDictionary *raw in list) {
            NSString *name = RVString(raw[self.plex ? @"title" : @"Name"]), *key = RVString(raw[self.plex ? @"key" : @"Id"]);
            if (!key.length || !name.length || [raw[@"type"] isEqual:@"photo"]) continue;
            [libraries addObject:@{@"kind":@"library",@"title":name,@"id":key}];
        }
        NSMutableArray *rows = [NSMutableArray array];
        NSDictionary *paging = @{@"X-Plex-Container-Start":@0,@"X-Plex-Container-Size":@24};
        NSDictionary *params = @{@"Fields":fields,@"Limit":@24,@"MediaTypes":@"Video"};
        [self get:self.plex ? @"/hubs/continueWatching" : [self userPath:@"Items/Resume"]
            query:self.plex ? paging : params reply:^(id watch,NSString *watchError) {
            NSArray *resume = self.plex ? RVPlexItems(watch) : RVMediaBrowserItems([watch isKindOfClass:[NSDictionary class]] ? watch[@"Items"] : nil);
            if (resume.count) [rows addObject:RVShelf(@"Συνέχισε την παρακολούθηση",resume)];
            [self get:self.plex ? @"/library/recentlyAdded" : [self userPath:@"Items/Latest"]
                query:self.plex ? paging : params reply:^(id recent,NSString *recentError) {
                NSArray *latest = self.plex ? RVPlexItems(recent) : RVMediaBrowserItems(recent);
                if (latest.count) [rows addObject:RVShelf(@"Πρόσφατες προσθήκες",latest)];
                if (libraries.count) [rows addObject:RVShelf(@"Βιβλιοθήκες",libraries)];
                reply(rows,rows.count ? nil : recentError ?: watchError ?: @"Δεν υπάρχουν διαθέσιμοι τίτλοι.");
            }];
        }];
    }];
}

- (void)list:(NSDictionary *)scope start:(NSUInteger)start reply:(RVReply)reply {
    NSString *key = RVEscape(scope[@"id"]), *query = scope[@"query"], *path;
    NSMutableDictionary *params = [NSMutableDictionary dictionary];
    if (self.plex) {
        params[@"X-Plex-Container-Start"] = @(start);
        params[@"X-Plex-Container-Size"] = @(pageSize);
        if (query) { path = @"/search"; params[@"query"] = query; }
        else if ([scope[@"kind"] isEqual:@"library"]) path = [NSString stringWithFormat:@"/library/sections/%@/all",key];
        else path = [NSString stringWithFormat:@"/library/metadata/%@/children",key];
    } else {
        path = [self userPath:@"Items"];
        params[@"Fields"] = fields;
        params[@"StartIndex"] = @(start);
        params[@"Limit"] = @(pageSize);
        if (query) { params[@"SearchTerm"] = query; params[@"Recursive"] = @"true"; }
        else params[@"ParentId"] = scope[@"id"];
    }
    [self get:path query:params reply:^(id response, NSString *error) {
        if (![response isKindOfClass:[NSDictionary class]]) { reply(nil,error ?: @"Άγνωστη μορφή λίστας."); return; }
        NSArray *items = self.plex ? RVPlexItems(response) : RVMediaBrowserItems(response[@"Items"]);
        NSUInteger total = RVString(response[self.plex ? @"totalSize" : @"TotalRecordCount"]).integerValue;
        NSUInteger count = [response[self.plex ? @"Metadata" : @"Items"] isKindOfClass:[NSArray class]] ?
            [response[self.plex ? @"Metadata" : @"Items"] count] : 0;
        BOOL more = count > 0 && (total ? start + count < total : count == pageSize);
        reply(@{@"items":items,@"next":more ? @(start+count) : @0},nil);
    }];
}

- (void)channels:(RVReply)reply {
    NSURL *url = RVWebURL(self.settings[@"playlist"]);
    [self request:url headers:nil post:nil json:NO reply:^(NSData *data,NSString *error) {
        if (error) { reply(nil,error); return; }
        dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT,0),^{
            NSArray *items = RVPlaylist(data,url);
            dispatch_async(dispatch_get_main_queue(),^{ if (self->_network) reply(items,items.count ? nil : @"Δεν βρέθηκαν κανάλια HTTP ή HTTPS."); });
        });
    }];
}

- (void)image:(NSDictionary *)item hero:(BOOL)hero reply:(RVReply)reply {
    NSString *path = item[hero ? @"art" : @"thumb"];
    if (!path.length) { reply(nil,nil); return; }
    BOOL live = [item[@"kind"] isEqual:@"live"];
    NSURL *url;
    NSNumber *size = hero ? @1600 : @480;
    if (live) url = RVWebURL(path);
    else if (!RVPartPath(path)) { reply(nil,nil); return; }
    else if (self.plex) url = [self url:@"/photo/:/transcode" query:@{@"width":size,@"height":size,@"minSize":@0,@"url":path}];
    else url = [self url:path query:@{@"MaxWidth":size,@"Quality":@88}];
    [self request:url headers:live ? nil : [self headers:self.settings[@"token"]] post:nil json:NO reply:reply];
}
- (NSURL *)stream:(NSDictionary *)item session:(NSString *)session transcode:(BOOL)transcode {
    if ([item[@"kind"] isEqual:@"live"]) return RVWebURL(item[@"stream"]);
    if ([item[@"kind"] isEqual:@"file"]) return [NSURL fileURLWithPath:item[@"path"]];
    NSString *key = RVEscape(item[@"id"]);
    if (!key.length || RVFolder(item)) return nil;
    BOOL audio = [@[@"track",@"audio"] containsObject:item[@"kind"]];
    if (self.plex) {
        NSMutableDictionary *params = [[self headers:self.settings[@"token"]] mutableCopy];
        params[@"X-Plex-Session-Identifier"] = session;
        NSString *part = item[@"part"];
        BOOL h264 = [item[@"codec"] isEqual:@"h264"] && [@[@"mp4",@"mov",@"m4v"] containsObject:item[@"container"] ?: @""];
        if (!transcode && part.length && (audio || h264)) return [self url:part query:params];
        // AVC + AAC in MPEG-TS works with the pre-fMP4 AVFoundation HLS reader.
        NSString *type = audio ? @"music" : @"video";
        [params addEntriesFromDictionary:@{@"session":session,@"protocol":@"hls",@"context":@"streaming",
            @"path":[@"/library/metadata/" stringByAppendingString:key],@"mediaIndex":@0,@"partIndex":@0,
            @"directPlay":@0,@"directStream":@0,@"directStreamAudio":@0,@"container":@"mpegts",
            @"segmentFormat":@"mpegts",@"videoCodec":@"h264",@"videoResolution":@"1920x1080",
            @"videoQuality":@90,@"maxVideoBitrate":@10000,@"audioCodec":@"aac",@"audioChannels":@2,
            @"audioBitrate":@192,@"subtitles":@"burn",@"hasMDE":@1,@"fastSeek":@1,
            @"X-Plex-Client-Profile-Extra": audio ?
            @"add-transcode-target(type=musicProfile&context=streaming&protocol=hls&container=mpegts&audioCodec=aac)" :
            @"add-transcode-target(type=videoProfile&context=streaming&protocol=hls&container=mpegts&videoCodec=h264&audioCodec=aac)"}];
        return [self url:[NSString stringWithFormat:@"/%@/:/transcode/universal/start.m3u8",type] query:params];
    }
    NSString *auth = [self.settings[@"type"] isEqual:@"Emby"] ? @"api_key" : @"ApiKey";
    NSDictionary *params = @{auth:self.settings[@"token"] ?: @"",@"DeviceId":RVDevice(),@"PlaySessionId":session,
        @"VideoCodec":@"h264",@"AudioCodec":@"aac",@"MaxAudioChannels":@2,@"VideoBitrate":@9000000,
        @"AudioBitrate":@192000,@"SegmentContainer":@"ts",@"MaxWidth":@1920};
    return [self url:[NSString stringWithFormat:audio ? @"/Audio/%@/stream.mp3" : @"/Videos/%@/master.m3u8",key] query:params];
}

- (void)report:(NSDictionary *)item session:(NSString *)session time:(double)seconds state:(NSString *)state {
    if (!item[@"id"] || !session || !isfinite(seconds) || seconds < 0) return;
    NSURL *url;
    NSDictionary *body;
    if (self.plex) {
        url = [self url:@"/:/timeline" query:@{@"key":[@"/library/metadata/" stringByAppendingString:item[@"id"]],
            @"ratingKey":item[@"id"],@"time":@(llround(seconds*1000)),@"duration":@(llround([item[@"duration"] doubleValue]*1000)),
            @"identifier":@"com.plexapp.plugins.library",@"state":[state isEqual:@"start"] ? @"playing" : state,
            @"X-Plex-Session-Identifier":session}];
        body = @{};
    } else {
        NSString *path = [state isEqual:@"start"] ? @"/Sessions/Playing" :
            [state isEqual:@"stopped"] ? @"/Sessions/Playing/Stopped" : @"/Sessions/Playing/Progress";
        url = [self url:path query:nil];
        body = @{@"ItemId":item[@"id"],@"PlaySessionId":session,@"PositionTicks":@(llround(seconds*1e7)),
                 @"IsPaused":@([state isEqual:@"paused"]),@"CanSeek":@YES};
    }
    [self request:url headers:[self headers:self.settings[@"token"]] post:body json:NO reply:^(id value,NSString *error){}];
}
@end

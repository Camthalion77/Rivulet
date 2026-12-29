// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
#import "TVView.h"
#import "Motion.h"
#import "Server.h"
#import "Canvas.h"
#import <AVFoundation/AVFoundation.h>
#import <QuartzCore/QuartzCore.h>

static NSString *const homeTitle = @"Αρχική";
static NSString *const liveTitle = @"Ζωντανή TV";
static CFTimeInterval now(void) { return CACurrentMediaTime(); }
static NSColor *shade(CGFloat alpha) { return [NSColor colorWithCalibratedWhite:.025 alpha:alpha]; }
static NSDictionary *action(NSString *title, NSString *kind) { return @{@"title":title,@"kind":kind}; }

@implementation TVView {
    RVServer *_server, *_pending;
    NSCache *_images;
    NSMutableSet *_loading;
    NSImage *_logo;
    NSArray *_rows, *_menu;
    NSMutableArray *_stack, *_hits;
    NSDictionary *_detail, *_hero;
    NSString *_page, *_message, *_form, *_notice;
    NSArray *_fields, *_labels;
    NSInteger _row, _column, _button, _choice, _heroIndex;
    NSUInteger _generation;
    BOOL _drawer, _busy, _reduceMotion, _framePending;
    RVMotion _panel, _marker, _lift, _vertical;
    NSInteger _leavingColumn;
    CGFloat _menuShift;
    CGFloat _scale, _width, _height, _fromX;
    CFTimeInterval _moved, _noticeUntil;
    NSTimer *_timer;
    AVPlayer *_player;
    AVPlayerLayer *_video;
    NSDictionary *_playing;
    NSString *_session;
    CFTimeInterval _hud, _reported, _started;
    BOOL _paused, _ready, _retried;
    double _resume;
}

- (BOOL)isFlipped { return YES; }
- (BOOL)acceptsFirstResponder { return YES; }
- (BOOL)isOpaque { return NO; }
- (void)redraw { self.needsDisplay = YES; }
- (void)notify:(NSString *)message { _notice = message; _noticeUntil = now()+4; [self redraw]; }
// Animate only while the UI is moving. Repeated keys retarget the current frame.
- (void)nextMotionFrame {
    if (_framePending || _reduceMotion || _player) return;
    CFTimeInterval t = now();
    if (!RVActive(_panel,t) && !RVActive(_marker,t) && !RVActive(_lift,t) &&
        !RVActive(_vertical,t) && t-_moved >= .6) return;
    _framePending = YES;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW,NSEC_PER_SEC/60),dispatch_get_main_queue(),^{
        self->_framePending = NO;
        if (!self->_player) [self redraw];
    });
}
- (void)setDrawerOpen:(BOOL)open {
    _drawer = open;
    RVMove(&_panel,open ? 1 : 0,_reduceMotion ? 0 : (open ? .275 : .21),now());
    [self redraw];
}
- (void)blendPage:(CGFloat)duration {
    if (_reduceMotion || _player || !self.layer) return;
    CATransition *fade = [CATransition animation];
    fade.type = kCATransitionFade;
    fade.duration = duration;
    fade.timingFunction = [CAMediaTimingFunction functionWithName:kCAMediaTimingFunctionEaseInEaseOut];
    [self.layer addAnimation:fade forKey:@"RivuletPage"];
}
- (void)prepare {
    NSWorkspace *workspace = [NSWorkspace sharedWorkspace];
    _reduceMotion = [workspace respondsToSelector:NSSelectorFromString(@"accessibilityDisplayShouldReduceMotion")] &&
        [[workspace valueForKey:@"accessibilityDisplayShouldReduceMotion"] boolValue];
    _images = [NSCache new]; _images.totalCostLimit = 72*1024*1024;
    _loading = [NSMutableSet set]; _stack = [NSMutableArray array]; _hits = [NSMutableArray array];
    _logo = [[NSImage alloc] initWithContentsOfFile:[[NSBundle mainBundle] pathForResource:@"Logo" ofType:@"png"]];
    _rows = @[]; _page = homeTitle; _row = -1;
}
- (void)start {
    [self prepare];
    _server = [[RVServer alloc] initWithSettings:RVReadSettings()];
    _timer = [NSTimer scheduledTimerWithTimeInterval:0.1 target:self selector:@selector(tick:) userInfo:nil repeats:YES];
    [self home];
}
- (void)shutdown {
    [_timer invalidate]; _timer = nil;
    [self stopVideo]; [_pending close]; [_server close];
}
- (void)clearForm {
    for (NSView *field in _fields) [field removeFromSuperview];
    _fields = nil; _form = nil;
    [self.window makeFirstResponder:self];
}
- (void)reset {
    ++_generation; [_pending close]; _pending = nil;
    [self clearForm];
    _marker = _lift = _vertical = (RVMotion){0}; _leavingColumn = -1;
    _panel = (RVMotion){0};
    _drawer = _busy = NO; _message = _notice = nil; _detail = nil;
    _row = -1; _column = _button = _heroIndex = 0; _moved = 0;
    [self redraw];
}
- (void)push {
    [self blendPage:.24];
    [_stack addObject:@{@"rows":_rows,@"page":_page,@"row":@(_row),@"column":@(_column),
        @"button":@(_button),@"heroIndex":@(_heroIndex),@"detail":_detail ?: @{},@"hero":_hero ?: @{},@"message":_message ?: @""}];
    [self reset];
}
- (void)back {
    if (_player) { [self stopVideo]; return; }
    if (_drawer) { [self setDrawerOpen:NO]; return; }
    if (!_stack.count) {
        if (_busy) { [self reset]; [self display:@[] title:homeTitle error:@"Η φόρτωση ακυρώθηκε."]; }
        [self showMenu]; return;
    }
    [self blendPage:.22];
    [self reset];
    NSDictionary *old = _stack.lastObject;
    [_stack removeLastObject];
    _rows = old[@"rows"]; _page = old[@"page"]; _row = [old[@"row"] integerValue]; _column = [old[@"column"] integerValue];
    _button = [old[@"button"] integerValue]; _heroIndex = [old[@"heroIndex"] integerValue];
    _detail = [old[@"detail"] count] ? old[@"detail"] : nil;
    _hero = [old[@"hero"] count] ? old[@"hero"] : nil;
    _message = old[@"message"];
    if (!_hero && !_rows.count && !_message.length) [self home];
}
- (NSArray *)items:(NSInteger)row {
    return row >= 0 && row < (NSInteger)_rows.count ? _rows[row][@"items"] : @[];
}
- (NSDictionary *)selected {
    NSArray *items = [self items:_row];
    return _row < 0 || _column >= (NSInteger)items.count ? _hero : items[_column];
}
- (NSArray *)heroes {
    for (NSDictionary *row in _rows) {
        NSArray *items = row[@"items"];
        if (items.count && ![@[@"library",@"next",@"server"] containsObject:items[0][@"kind"]])
            return [items subarrayWithRange:NSMakeRange(0,MIN(items.count,5))];
    }
    return @[];
}
- (void)display:(NSArray *)rows title:(NSString *)title error:(NSString *)error {
    if (_busy) [self blendPage:.23];
    _page = title; _rows = rows ?: @[]; _message = error;
    _heroIndex = _button = _column = 0; _busy = NO;
    _hero = self.heroes.firstObject;
    _row = _hero || !_rows.count ? -1 : 0;
    if (!_rows.count && !error) _message = @"Δεν βρέθηκαν αποτελέσματα.";
    [self redraw];
}
- (void)loading:(NSString *)message {
    _busy = YES; _message = message; _hero = nil; _rows = @[]; [self redraw];
}
- (void)home {
    [self reset]; [_stack removeAllObjects]; _page = homeTitle;
    if (![_server.settings[@"base"] length]) {
        if ([_server.settings[@"playlist"] length]) { [self television]; return; }
        [self display:@[] title:homeTitle error:@"Σύνδεσε μια βιβλιοθήκη ή μια λίστα καναλιών."];
        [self showMenu]; return;
    }
    [self loading:@"Φόρτωση βιβλιοθηκών…"];
    NSUInteger g = _generation;
    [_server home:^(NSArray *rows,NSString *error) {
        if (g == self->_generation) [self display:rows title:homeTitle error:error];
    }];
}
- (void)television {
    [self loading:@"Φόρτωση καναλιών…"];
    NSUInteger g = _generation;
    [_server channels:^(NSArray *channels,NSString *error) {
        if (g != self->_generation) return;
        NSMutableArray *rows = [NSMutableArray array];
        NSMutableDictionary *groups = [NSMutableDictionary dictionary];
        for (NSDictionary *channel in channels) {
            NSString *key = [channel[@"meta"] length] ? channel[@"meta"] : @"Κανάλια";
            if (!groups[key]) { groups[key] = [NSMutableArray array]; [rows addObject:RVShelf(key,groups[key])]; }
            [groups[key] addObject:channel];
        }
        [self display:rows title:liveTitle error:error];
    }];
}
- (void)browse:(NSDictionary *)scope start:(NSUInteger)start {
    [self loading:@"Φόρτωση…"];
    NSUInteger g = _generation;
    [_server list:scope start:start reply:^(NSDictionary *result,NSString *error) {
        if (g != self->_generation) return;
        NSArray *items = result[@"items"];
        NSMutableArray *rows = [NSMutableArray array];
        for (NSUInteger i=0; i<items.count; i+=10) {
            NSString *name = [NSString stringWithFormat:@"%@   ·   %lu–%lu",scope[@"title"],(unsigned long)(start+i+1),(unsigned long)(start+MIN(items.count,i+10))];
            [rows addObject:RVShelf(name,[items subarrayWithRange:NSMakeRange(i,MIN(10,items.count-i))])];
        }
        if ([result[@"next"] integerValue]) [rows addObject:RVShelf(@"Περισσότερα",@[
            @{@"kind":@"next",@"title":@"Επόμενη σελίδα  ›",@"scope":scope,@"start":result[@"next"]}])];
        [self display:rows title:scope[@"title"] error:error];
    }];
}
- (void)showMenu {
    if (_form || _busy) return;
    NSMutableArray *menu = [NSMutableArray array];
    if (_server.settings.count) [menu addObject:action(homeTitle,@"home")];
    if ([_server.settings[@"base"] length]) {
        [menu addObject:action(@"Αναζήτηση",@"search")];
        [menu addObject:action(@"Η λίστα μου",@"list")];
    }
    if ([_server.settings[@"playlist"] length]) [menu addObject:action(liveTitle,@"live")];
    [menu addObjectsFromArray:@[action(@"Σύνδεση Plex",@"pin"),action(@"Plex με διεύθυνση",@"Plex"),
        action(@"Jellyfin",@"Jellyfin"),action(@"Emby",@"Emby"), action(@"Λίστα M3U / HLS",@"playlist"),
        action(@"Άνοιγμα αρχείου…",@"file")]];
    if (_server.settings.count) [menu addObject:action(@"Αποσύνδεση όλων",@"disconnect")];
    [menu addObject:action(@"Έξοδος",@"quit")];
    _menu = menu; _choice = 0; _marker = (RVMotion){0}; [self setDrawerOpen:YES];
}
- (NSString *)listKey {
    NSDictionary *s = _server.settings;
    return [NSString stringWithFormat:@"%@|%@|%@",s[@"type"],s[@"base"],s[@"user"] ?: RVString(s[@"profile"])];
}
- (NSArray *)favorites {
    return [[NSUserDefaults standardUserDefaults] arrayForKey:self.listKey] ?: @[];
}
- (NSInteger)favoriteIndex:(NSDictionary *)item {
    return [[self.favorites valueForKey:@"id"] indexOfObject:item[@"id"] ?: @""];
}
- (void)toggleFavorite {
    NSMutableArray *items = [self.favorites mutableCopy];
    NSInteger idx = [self favoriteIndex:_hero];
    if (idx == NSNotFound) {
        NSMutableDictionary *copy = [_hero mutableCopy];
        [copy removeObjectForKey:@"part"];
        [items insertObject:copy atIndex:0]; [self notify:@"Προστέθηκε στη λίστα σου."];
    } else { [items removeObjectAtIndex:idx]; [self notify:@"Αφαιρέθηκε από τη λίστα σου."]; }
    [[NSUserDefaults standardUserDefaults] setObject:items forKey:self.listKey];
}
- (void)choose:(NSString *)kind {
    [self setDrawerOpen:NO];
    if ([kind isEqual:@"home"]) [self blendPage:.21];
    if ([kind isEqual:@"quit"]) { [NSApp terminate:nil]; return; }
    if ([kind isEqual:@"home"]) { [self home]; return; }
    if ([kind isEqual:@"file"]) {
        NSOpenPanel *panel = [NSOpenPanel openPanel];
        panel.allowedFileTypes = @[@"mov",@"mp4",@"m4v",@"mp3",@"m4a",@"aac",@"wav"];
        if ([panel runModal] == NSFileHandlingPanelOKButton)
            [self play:@{@"kind":@"file",@"path":panel.URL.path,@"title":panel.URL.lastPathComponent} resume:NO];
        [self redraw]; return;
    }
    [self push];
    if ([kind isEqual:@"live"]) [self television];
    else if ([kind isEqual:@"pin"]) [self linkPlex:nil deadline:now()+240];
    else if ([kind isEqual:@"list"]) {
        NSArray *items = self.favorites;
        [self display:items.count ? @[RVShelf(@"Η λίστα μου",items)] : @[] title:@"Η λίστα μου" error:nil];
    } else [self enter:kind];
}
- (void)install:(NSDictionary *)settings {
    BOOL saved = RVSaveSettings(settings);
    [_server close]; _server = [[RVServer alloc] initWithSettings:settings];
    [_images removeAllObjects]; [_loading removeAllObjects];
    [self home];
    if (!saved) [self notify:@"Η αλλαγή δεν αποθηκεύτηκε στην Κλειδοθήκη."];
}
- (void)verify:(NSDictionary *)config {
    [_pending close]; _pending = [[RVServer alloc] initWithSettings:config];
    _busy = YES; _message = @"Έλεγχος σύνδεσης…"; [self redraw];
    NSUInteger g = _generation;
    [_pending home:^(NSArray *rows, NSString *error) {
        if (g != self->_generation) return;
        self->_busy = NO;
        if (error) { self->_message = error; [self notify:error]; return; }
        [self install:config];
    }];
}
- (void)linkPlex:(NSString *)pin deadline:(CFTimeInterval)deadline {
    if (!pin) {
        [self loading:@"Αίτημα κωδικού Plex…"];
        _pending = [[RVServer alloc] initWithSettings:@{@"type":@"Plex"}];
    }
    NSUInteger g = _generation;
    [_pending pin:pin reply:^(NSDictionary *result, NSString *error) {
        if (g != self->_generation) return;
        if (error || now() >= deadline || ![result isKindOfClass:[NSDictionary class]] || !RVString(result[@"id"]).length) {
            [self display:@[] title:@"Plex" error:error ?: @"Ο κωδικός έληξε. Δοκίμασε ξανά."]; return;
        }
        NSString *token = RVString(result[@"authToken"]);
        if (token.length) {
            [self loading:@"Αναζήτηση διακομιστών Plex…"];
            [self->_pending serversForToken:token reply:^(NSArray *servers,NSString *why) {
                if (g != self->_generation) return;
                [self display:servers.count ? @[RVShelf(@"Διάλεξε διακομιστή",servers)] : @[] title:@"Plex" error:why];
            }];
        } else {
            if (!pin) [self loading:[NSString stringWithFormat:@"plex.tv/link     •     %@",RVString(result[@"code"])]];
            dispatch_after(dispatch_time(DISPATCH_TIME_NOW,3*NSEC_PER_SEC),dispatch_get_main_queue(),^{
                if (g == self->_generation) [self linkPlex:RVString(result[@"id"]) deadline:deadline];
            });
        }
    }];
}
- (void)enter:(NSString *)kind {
    _form = kind; _message = nil;
    BOOL isPlex = [kind isEqual:@"Plex"];
    if ([kind isEqual:@"search"]) _labels = @[@"Τίτλος"];
    else if ([kind isEqual:@"playlist"]) _labels = @[@"Διεύθυνση M3U ή HLS  ·  http:// ή https://"];
    else if ([kind isEqual:@"disconnect"]) _labels = @[];
    else if (isPlex) _labels = @[@"Διεύθυνση Plex  ·  π.χ. http://server.local:32400",@"X-Plex-Token  ·  προαιρετικό σε ανοικτό τοπικό server"];
    else _labels = @[@"Διεύθυνση διακομιστή  ·  http:// ή https://",@"Όνομα χρήστη",@"Κωδικός"];
    NSMutableArray *fields = [NSMutableArray array];
    for (NSUInteger i=0; i<_labels.count; i++) {
        BOOL secure = (i > 0 && i == _labels.count-1) || [kind isEqual:@"playlist"];
        NSTextField *f = secure ? [[NSSecureTextField alloc] initWithFrame:NSZeroRect] : [[NSTextField alloc] initWithFrame:NSZeroRect];
        f.delegate = self; f.bordered = NO; f.focusRingType = NSFocusRingTypeNone;
        f.drawsBackground = YES; f.backgroundColor = [NSColor colorWithCalibratedWhite:.15 alpha:1];
        f.textColor = RVWhite(1);
        [[f cell] setScrollable:YES]; [[f cell] setWraps:NO];
        if (i == 0 && [kind isEqual:_server.settings[@"type"]]) f.stringValue = RVString(_server.settings[@"base"]);
        [self addSubview:f]; [fields addObject:f];
    }
    _fields = fields; [self layoutFields];
    [self.window makeFirstResponder:fields.firstObject ?: self]; [self redraw];
}
- (void)layoutFields {
    if (!_fields.count) return;
    CGFloat s = MIN(self.bounds.size.width/1280,self.bounds.size.height/720);
    CGFloat y = (self.bounds.size.height-720*s)/2;
    for (NSUInteger i=0; i<_fields.count; i++) {
        NSTextField *f = _fields[i];
        f.font = [NSFont systemFontOfSize:24*s];
        f.frame = NSMakeRect(self.bounds.size.width/2-332*s,y+(214+i*98)*s,664*s,36*s);
    }
}
- (void)setFrameSize:(NSSize)size { [super setFrameSize:size]; [self layoutFields]; _video.frame = self.videoHost.bounds; }
- (BOOL)control:(NSControl *)control textView:(NSTextView *)view doCommandBySelector:(SEL)command {
    if (command == @selector(cancelOperation:)) { [self back]; return YES; }
    NSInteger index = [_fields indexOfObject:control];
    BOOL next = command == @selector(insertNewline:) || command == @selector(insertTab:) || command == @selector(moveDown:);
    BOOL prev = command == @selector(insertBacktab:) || command == @selector(moveUp:);
    if (!next && !prev) return NO;
    if (next && index+1 == (NSInteger)_fields.count) [self submit];
    else [self.window makeFirstResponder:_fields[MAX(0,index+(prev ? -1 : 1))]];
    return YES;
}
- (void)submit {
    if (_busy) return;
    if ([_form isEqual:@"disconnect"]) {
        [[NSUserDefaults standardUserDefaults] removeObjectForKey:self.listKey];
        [self install:@{}]; return;
    }
    NSString *s = RVTrim([_fields[0] stringValue]);
    if ([_form isEqual:@"search"]) {
        if (!s.length) return;
        [self clearForm]; [self browse:@{@"query":s,@"title":s} start:0]; return;
    }
    NSURL *url = RVWebURL(s);
    BOOL playlist = [_form isEqual:@"playlist"];
    if (!url || (!playlist && url.query)) { [self notify:@"Χρειάζεται πλήρης διεύθυνση HTTP ή HTTPS."]; return; }
    NSUInteger g = _generation;
    NSMutableDictionary *config = [NSMutableDictionary dictionary];
    if (playlist) {
        [config addEntriesFromDictionary:_server.settings]; config[@"playlist"] = s;
        [_pending close]; _pending = [[RVServer alloc] initWithSettings:config];
        _busy = YES; [self notify:@"Έλεγχος λίστας…"];
        [_pending channels:^(NSArray *items,NSString *error) {
            if (g != self->_generation) return;
            self->_busy = NO;
            if (error) { [self notify:error]; return; }
            [self install:config];
            if (config[@"base"]) { [self reset]; [self television]; }
        }];
        return;
    }
    while ([s hasSuffix:@"/"]) s = [s substringToIndex:s.length-1];
    if (_server.settings[@"playlist"]) config[@"playlist"] = _server.settings[@"playlist"];
    config[@"base"] = s; config[@"type"] = _form; config[@"profile"] = [[NSUUID UUID] UUIDString];
    if ([_form isEqual:@"Plex"]) {
        config[@"token"] = RVTrim([_fields[1] stringValue]);
        [self verify:config]; return;
    }
    [_pending close]; _pending = [[RVServer alloc] initWithSettings:config];
    _busy = YES; [self notify:@"Σύνδεση…"];
    [_pending login:RVTrim([_fields[1] stringValue]) password:[_fields[2] stringValue] reply:^(NSDictionary *auth,NSString *error) {
        if (g != self->_generation) return;
        self->_busy = NO;
        if (error) { [self notify:error]; return; }
        [config addEntriesFromDictionary:auth]; [self verify:config];
    }];
}

// MARK: - Playback. The video layer is on a sibling below this transparent HUD.
- (double)position {
    double seconds = CMTimeGetSeconds(_player.currentTime);
    return isfinite(seconds) && seconds >= 0 ? seconds : 0;
}
- (double)duration {
    double seconds = CMTimeGetSeconds(_player.currentItem.duration);
    return isfinite(seconds) && seconds > 0 ? seconds : [_playing[@"duration"] doubleValue];
}
- (void)play:(NSDictionary *)item resume:(BOOL)resume {
    _playing = item; _session = [[NSUUID UUID] UUIDString];
    _resume = resume ? [item[@"position"] doubleValue] : 0;
    _retried = _paused = NO;
    [self loadVideo];
}
- (void)loadVideo {
    NSURL *url = [_server stream:_playing session:_session transcode:_retried];
    if (!url) { [self stopVideo]; [self notify:@"Ο τίτλος δεν έχει διαθέσιμη ροή."]; return; }
    [[NSNotificationCenter defaultCenter] removeObserver:self name:AVPlayerItemDidPlayToEndTimeNotification object:nil];
    [[NSNotificationCenter defaultCenter] removeObserver:self name:AVPlayerItemFailedToPlayToEndTimeNotification object:nil];
    [_player pause]; [_video removeFromSuperlayer];
    _player = [AVPlayer playerWithURL:url];
    _video = [AVPlayerLayer playerLayerWithPlayer:_player];
    _video.frame = self.videoHost.bounds; _video.autoresizingMask = kCALayerWidthSizable|kCALayerHeightSizable;
    _video.videoGravity = AVLayerVideoGravityResizeAspect;
    [self.videoHost.layer addSublayer:_video];
    _ready = NO; _started = now(); _hud = now()+4;
    [[NSNotificationCenter defaultCenter] addObserver:self selector:@selector(ended:) name:AVPlayerItemDidPlayToEndTimeNotification object:_player.currentItem];
    [[NSNotificationCenter defaultCenter] addObserver:self selector:@selector(ended:) name:AVPlayerItemFailedToPlayToEndTimeNotification object:_player.currentItem];
    [_player play]; [self redraw];
}
- (void)ended:(NSNotification *)note {
    dispatch_async(dispatch_get_main_queue(),^{
        if (note.object != self->_player.currentItem) return;
        if ([note.name isEqual:AVPlayerItemFailedToPlayToEndTimeNotification]) [self failedVideo];
        else [self stopVideo];
    });
}
- (void)failedVideo {
    if (!_retried && _server.plex && _playing[@"id"] &&
        ![[_server stream:_playing session:_session transcode:YES].path isEqual:[_player.currentItem.asset isKindOfClass:[AVURLAsset class]] ? [(AVURLAsset *)_player.currentItem.asset URL].path : @""]) {
        _retried = YES; if (_ready) _resume = self.position;
        [self loadVideo]; return;
    }
    [self stopVideo]; [self notify:@"Η ροή δεν παίζει. Δοκίμασε HLS με H.264 και ήχο AAC."];
}
- (void)stopVideo {
    if (_ready && _player) [_server report:_playing session:_session time:self.position state:@"stopped"];
    [[NSNotificationCenter defaultCenter] removeObserver:self name:AVPlayerItemDidPlayToEndTimeNotification object:nil];
    [[NSNotificationCenter defaultCenter] removeObserver:self name:AVPlayerItemFailedToPlayToEndTimeNotification object:nil];
    [_player pause]; [_video removeFromSuperlayer]; _video = nil;
    _player = nil; _playing = nil; _ready = NO; [self redraw];
}
- (void)toggleVideo {
    if (!_player) return;
    _paused = !_paused;
    if (_paused) [_player pause]; else [_player play];
    _hud = now()+3; _reported = 0; [self redraw];
}
- (void)seek:(double)delta {
    if (!_ready || [_playing[@"kind"] isEqual:@"live"]) return;
    double target = MAX(0,self.position+delta);
    if (self.duration > 0) target = MIN(target,self.duration);
    [_player seekToTime:CMTimeMakeWithSeconds(target,600)];
    _hud = now()+3; [self redraw];
}
- (void)tick:(NSTimer *)timer {
    if (_notice && now() >= _noticeUntil) { _notice = nil; [self redraw]; }
    if (!_player) return;
    if (_player.currentItem.status == AVPlayerItemStatusFailed || _player.status == AVPlayerStatusFailed ||
        (!_ready && now()-_started > 40)) { [self failedVideo]; return; }
    if (!_ready && _player.currentItem.status == AVPlayerItemStatusReadyToPlay) {
        _ready = YES;
        if (_resume > 0 && _resume < self.duration-2) [_player seekToTime:CMTimeMakeWithSeconds(_resume,600)];
        [_server report:_playing session:_session time:_resume state:@"start"]; _reported = now();
    }
    if (_ready && now()-_reported > 10) {
        [_server report:_playing session:_session time:self.position state:_paused ? @"paused" : @"playing"];
        _reported = now();
    }
    if (_paused || !_ready || now() < _hud+.2) [self redraw];
}
// MARK: - Directional focus and navigation
- (NSArray *)buttons {
    if (!_hero) return @[];
    NSMutableArray *buttons = [NSMutableArray arrayWithObject:RVFolder(_hero) ? @"Άνοιγμα" : [_hero[@"position"] doubleValue] > 0 ? @"Συνέχεια" : @"Αναπαραγωγή"];
    if (_hero[@"id"]) {
        if (_detail && [_hero[@"position"] doubleValue] > 0) [buttons addObject:@"↺"];
        [buttons addObject:[self favoriteIndex:_hero] == NSNotFound ? @"+" : @"✓"];
        if (!_detail) [buttons addObject:@"ⓘ"];
    }
    if (!_detail && self.heroes.count > 1) [buttons addObject:@"›"];
    return buttons;
}
- (void)activate {
    if (_drawer) { [self choose:_menu[_choice][@"kind"]]; return; }
    if (_form) { [self submit]; return; }
    if (_busy) return;
    if (_player) { [self toggleVideo]; return; }
    NSDictionary *item = self.selected;
    if (!item) { [self showMenu]; return; }
    NSString *kind = item[@"kind"];
    if ([kind isEqual:@"server"]) {
        NSMutableDictionary *config = [@{@"type":@"Plex",@"base":item[@"base"],@"token":item[@"token"],@"profile":[[NSUUID UUID] UUIDString]} mutableCopy];
        if (_server.settings[@"playlist"]) config[@"playlist"] = _server.settings[@"playlist"];
        [self verify:config]; return;
    }
    if (_row < 0 && _button > 0) {
        NSString *button = self.buttons[_button];
        if ([button isEqual:@"+"] || [button isEqual:@"✓"]) { [self toggleFavorite]; return; }
        if ([button isEqual:@"›"]) {
            NSArray *heroes = self.heroes;
            [self blendPage:.29];
            _heroIndex = (_heroIndex+1)%heroes.count; _hero = heroes[_heroIndex]; [self redraw]; return;
        }
        if ([button isEqual:@"↺"]) { [self play:item resume:NO]; return; }
    }
    if ([kind isEqual:@"next"]) { [self push]; [self browse:item[@"scope"] start:[item[@"start"] unsignedIntegerValue]]; }
    else if ([kind isEqual:@"library"] || RVFolder(item)) { [self push]; [self browse:item start:0]; }
    else if ([_hero isEqual:item] && _row < 0 && _button == 0) [self play:item resume:YES];
    else if ([kind isEqual:@"live"]) [self play:item resume:NO];
    else {
        NSArray *source = [self items:MAX(0,_row)];
        NSMutableArray *related = [source mutableCopy]; [related removeObject:item];
        [self push]; _detail = _hero = item;
        _rows = related.count ? @[RVShelf(@"Στην ίδια σειρά",related)] : @[];
    }
}
- (CGFloat)offset {
    if (_row < 0) return 0;
    CGFloat target = MAX(0,_column-3)*240;
    if (_reduceMotion) return target;
    CGFloat t = MIN(1,(now()-_moved)/.6);
    // Rivulet/Views/Media/FocusScrollMotion.swift, cubic ease-out.
    return target+(_fromX-target)*pow(1-t,3);
}
- (void)moveX:(NSInteger)x y:(NSInteger)y {
    if (_player) { if (x) [self seek:x*10]; else { _hud = now()+3; [self redraw]; } return; }
    if (_drawer) {
        if (x > 0) [self setDrawerOpen:NO];
        else {
            NSInteger to = MIN(MAX(_choice+y,0),(NSInteger)_menu.count-1);
            if (to != _choice) {
                _choice = to;
                RVMove(&_marker,to,_reduceMotion ? 0 : .17,now());
            }
        }
    } else if (_form || _busy) return;
    else if (y && _rows.count) {
        NSInteger to = MIN((NSInteger)_rows.count-1,MAX(_hero ? -1 : 0,_row+y));
        if (_row != to) {
            [self blendPage:.17];
            _vertical = (RVMotion){y*42,0,now(),_reduceMotion ? 0 : .25};
            _lift = (RVMotion){0}; _leavingColumn = -1;
            _row = to; _moved = 0;
            _column = _row < 0 ? 0 : MAX(0,MIN(_column,(NSInteger)[self items:_row].count-1));
        }
    } else if (x) {
        if (x < 0 && (_row < 0 ? !_button : !_column)) { [self showMenu]; return; }
        if (_row < 0) {
            NSInteger to = MAX(0,MIN((NSInteger)self.buttons.count-1,_button+x));
            if (to!=_button) [self blendPage:.13];
            _button = to;
        }
        else {
            NSInteger to = MAX(0,MIN((NSInteger)[self items:_row].count-1,_column+x));
            if (to == _column) return;
            _fromX = self.offset; _moved = now();
            _leavingColumn = _column; _column = to;
            _lift = (RVMotion){0,1,_moved,_reduceMotion ? 0 : .18};
        }
    }
    [self redraw];
}
- (void)keyDown:(NSEvent *)event {
    switch (event.keyCode) {
        case 53: case 51: [self back]; break;
        case 123: [self moveX:-1 y:0]; break;
        case 124: [self moveX:1 y:0]; break;
        case 125: [self moveX:0 y:1]; break;
        case 126: [self moveX:0 y:-1]; break;
        case 36: case 76: case 49: if (!event.isARepeat) [self activate]; break;
        case 46: if (!_player) { if (_drawer) [self back]; else [self showMenu]; } break;
        case 15: if (!_player && !_form) [self home]; break;
        default: [super keyDown:event];
    }
}
- (void)hit:(NSRect)rect row:(NSInteger)row index:(NSInteger)index {
    if (row == -2) {
        if (!_drawer) return;
        rect.origin.x += _menuShift;
    }
    [_hits addObject:@[[NSValue valueWithRect:rect],@(row),@(index)]];
}
- (void)mouseDown:(NSEvent *)event {
    if (_player) { [self toggleVideo]; return; }
    if (_scale <= 0) return;
    NSPoint p = [self convertPoint:event.locationInWindow fromView:nil];
    p.x /= _scale; p.y /= _scale;
    for (NSArray *hit in _hits.reverseObjectEnumerator) {
        if (!NSPointInRect(p,[hit[0] rectValue])) continue;
        NSInteger r = [hit[1] integerValue], i = [hit[2] integerValue];
        if (_drawer != (r == -2)) continue;
        if (r == -4) { [self back]; return; }
        if (r == -3) { [self showMenu]; return; }
        if (r == -2) _choice = i;
        else if (r == -1) { _row = -1; _button = i; }
        else { _row = r; _column = i; _moved = 0; }
        [self activate]; return;
    }
    if (_drawer) [self back];
}
- (void)rightMouseDown:(NSEvent *)event { [self back]; }

// MARK: - Artwork and TV layout, in 1280 × 720 design units
- (NSImage *)art:(NSDictionary *)item hero:(BOOL)hero {
    NSString *path = item[hero ? @"art" : @"thumb"];
    if (!path.length) return nil;
    NSString *key = [NSString stringWithFormat:@"%d%@",hero,path];
    id cached = [_images objectForKey:key];
    if (cached) return cached == [NSNull null] ? nil : cached;
    if ([_loading containsObject:key]) return nil;
    [_loading addObject:key];
    [_server image:item hero:hero reply:^(NSData *data,NSString *error) {
        NSImage *image = data.length ? [[NSImage alloc] initWithData:data] : nil;
        [self->_loading removeObject:key];
        if (hero && image && !self->_drawer && !self->_form &&
            [path isEqual:self.selected[@"art"]]) [self blendPage:.23];
        [self->_images setObject:image ?: (id)[NSNull null] forKey:key cost:image ? (NSUInteger)(image.size.width*image.size.height*4) : 1];
        [self redraw];
    }];
    return nil;
}
- (void)backdrop:(NSDictionary *)item {
    NSRect frame = NSMakeRect(0,0,_width,_height);
    NSColor *blue = [NSColor colorWithCalibratedRed:.055 green:.18 blue:.23 alpha:1];
    [[[NSGradient alloc] initWithStartingColor:blue endingColor:[NSColor blackColor]] drawInRect:frame angle:65];
    NSImage *image = [self art:item hero:YES];
    if (image) RVImage(image,frame,0,NO);
    else RVImage(_logo,NSMakeRect(_width*.52,_height*.08,_width*.39,_height*.54),0,YES);
    RVFade(NSMakeRect(0,0,_width*.76,_height),0,.55,0);
    RVFade(NSMakeRect(0,_height*.23,_width,_height*.77),90,0,.98);
}
- (void)drawButtons:(CGFloat)y {
    NSArray *buttons = self.buttons;
    CGFloat x = 53;
    for (NSInteger i=0; i<(NSInteger)buttons.count; i++) {
        BOOL active = !_drawer && _button == i, primary = !i;
        NSRect r = NSMakeRect(x,y,primary ? 218 : 44,44);
        RVBox(active ? NSInsetRect(r,-3,-3) : r,active ? 25 : 22,active ? RVWhite(1) : RVWhite(.14));
        if (primary) RVPlayGlyph(NSMakePoint(x+26,y+22),14,active ? shade(1) : RVWhite(1));
        RVText(buttons[i],primary ? NSMakeRect(x+34,y+10,170,27) : NSMakeRect(x,y+5,44,36),
            primary ? 19 : 26,primary,active ? -1 : 1,YES);
        [self hit:r row:-1 index:i];
        x += r.size.width+16;
    }
    if (!_detail && self.heroes.count > 1) {
        NSInteger count = self.heroes.count;
        CGFloat left = _width/2-(count*14+12)/2;
        for (NSInteger i=0; i<count; i++) {
            BOOL active = i == _heroIndex;
            RVBox(NSMakeRect(left,y+90,active ? 18 : 6,6),3,RVWhite(active ? .98 : .36));
            left += active ? 26 : 14;
        }
    }
}
- (void)drawShelves:(CGFloat)y {
    y += RVSample(_vertical,now());
    CGFloat lift = _lift.end == 1 ? RVSample(_lift,now()) : 1;
    NSInteger first = MAX(0,_row);
    for (NSInteger row=first; row<(NSInteger)_rows.count && y < _height; row++,y+=218) {
        NSArray *items = [self items:row];
        RVText(_rows[row][@"name"],NSMakeRect(53,y,_width-110,29),21,YES,_row == row ? 1 : .72,NO);
        CGFloat offset = row == _row ? self.offset : 0;
        NSInteger start = MAX(0,(NSInteger)floor(offset/240)-1);
        for (NSInteger i=start; i<(NSInteger)items.count; i++) {
            CGFloat x = 53+i*240-offset;
            if (x > _width+12) break;
            NSDictionary *item = items[i];
            BOOL focused = row == _row && i == _column && !_drawer;
            NSRect tile = NSMakeRect(x,y+40,216,122);
            CGFloat emphasis = focused ? lift : (row == _row && i == _leavingColumn && !_drawer ? 1-lift : 0);
            if (emphasis > 0) {
                tile = NSInsetRect(tile,-7*emphasis,-4*emphasis);
                RVBox(NSInsetRect(tile,-3*emphasis,-3*emphasis),15,RVWhite(emphasis));
            }
            RVBox(tile,12,[NSColor colorWithCalibratedRed:.09 green:.155 blue:.19 alpha:1]);
            NSImage *poster = [self art:item hero:NO];
            if (poster) {
                BOOL fit = [item[@"kind"] isEqual:@"live"] || poster.size.height > poster.size.width;
                if (fit) {
                    RVImage(poster,tile,12,NO); RVBox(tile,12,shade(.77));
                }
                RVImage(poster,tile,12,fit);
            } else RVText(item[@"title"],NSInsetRect(tile,12,32),19,YES,.92,YES);
            double duration = [item[@"duration"] doubleValue], position = [item[@"position"] doubleValue];
            if (duration > 0 && position > 0) {
                NSRect bar = NSMakeRect(x+10,y+148,196,5);
                RVBox(bar,2,shade(.65)); bar.size.width *= MIN(1,position/duration); RVBox(bar,2,RVWhite(1));
            }
            RVText(item[@"title"],NSMakeRect(x,y+175,216,26),17,focused,focused ? 1 : .7,NO);
            [self hit:tile row:row index:i];
        }
    }

}
- (void)drawPage {
    NSDictionary *item = self.selected;
    [self backdrop:item];
    if (!_detail || _row >= 0) {
        CGFloat width = MIN(390,MAX(155,_page.length*14+76));
        NSRect r = NSMakeRect(32,34,width,42);
        RVBox(r,21,shade(.48)); RVBox(NSMakeRect(36,38,34,34),17,RVWhite(.17));
        RVText(@"‹",NSMakeRect(10,36,22,38),27,YES,.92,YES);
        RVHomeGlyph(NSMakePoint(53,54),19);
        RVText(_page,NSMakeRect(80,43,width-61,27),20,YES,1,NO);
        [self hit:r row:-3 index:0];
    }
    if (!item) {
        if (_drawer) {
            RVText(@"Rivulet",NSMakeRect(_width*.515,_height*.6,_width*.4,66),54,YES,1,YES);
            RVText(@"Plex    ·    Jellyfin    ·    Emby    ·    Live TV",NSMakeRect(_width*.48,_height*.72,_width*.47,32),19,NO,.72,YES);
        } else {
            RVBox(NSMakeRect(40,_height*.53,_width-80,113),20,shade(.72));
            RVText(_message,NSMakeRect(62,_height*.53+19,_width-124,65),29,YES,1,YES);
            RVText(_busy ? @"Esc  ·  Ακύρωση" : @"Enter  ·  Μενού          Esc  ·  Πίσω",NSMakeRect(55,_height*.53+78,_width-110,24),17,NO,.7,YES);
        }
        return;
    }
    BOOL top = _row < 0;
    CGFloat baseline = top ? _height*(_detail ? .82 : .665) : _height*.39;
    CGFloat blurb = [item[@"summary"] length] ? (_detail && top ? 98 : 48) : 0;
    RVText(item[@"title"],NSMakeRect(52,baseline-blurb-112,_width*.76,65),45,YES,1,NO);
    NSString *meta = RVString(item[@"meta"]);
    if ([item[@"kind"] isEqual:@"live"]) meta = [@"●  Ζωντανά     " stringByAppendingString:meta];
    RVText(meta,NSMakeRect(54,baseline-blurb-48,_width*.7,28),18,YES,.96,NO);
    if (blurb) RVText(item[@"summary"],NSMakeRect(54,baseline-blurb-14,_width*.56,blurb),18,NO,.86,NO);
    if (top) [self drawButtons:baseline];
    [self drawShelves:top ? _height*(_detail ? .92 : .852) : baseline+19];
}
- (void)drawMenu {
    if (_drawer) [_hits removeAllObjects];
    CGFloat visibility = RVSample(_panel,now());
    RVBox(NSMakeRect(0,0,_width,_height),0,shade(.42*visibility));
    [NSGraphicsContext saveGraphicsState];
    _menuShift = -374*(1-visibility);
    NSAffineTransform *slide = [NSAffineTransform transform];
    [slide translateXBy:_menuShift yBy:0]; [slide concat];
    RVFade(NSMakeRect(0,0,618,_height),0,.99*visibility,0);
    RVBox(NSMakeRect(15,15,350,_height-30),28,shade(.89));
    RVImage(_logo,NSMakeRect(37,34,57,51),0,YES);
    RVText(@"Rivulet",NSMakeRect(103,41,230,44),30,YES,.95,NO);
    CGFloat step = MIN(61,(_height-151)/_menu.count);
    NSRect highlight = NSMakeRect(30,104+RVSample(_marker,now())*step,320,step-4);
    RVBox(highlight,highlight.size.height/2,RVWhite(.99));
    for (NSInteger i=0; i<(NSInteger)_menu.count; i++) {
        NSRect r = NSMakeRect(30,104+i*step,320,step-4);
        BOOL selected = i == _choice;
        NSRect label = NSMakeRect(52,NSMidY(r)-13,287,29);
        RVText(_menu[i][@"title"],label,20,selected,.86,NO);
        if (NSIntersectsRect(highlight,label)) {
            [NSGraphicsContext saveGraphicsState];
            [[NSBezierPath bezierPathWithRoundedRect:highlight xRadius:highlight.size.height/2 yRadius:highlight.size.height/2] addClip];
            RVText(_menu[i][@"title"],label,20,selected,-1,NO);
            [NSGraphicsContext restoreGraphicsState];
        }
        [self hit:r row:-2 index:i];
    }
    RVText(@"↑ ↓   Επιλογή       ↵   Άνοιγμα       Esc   Πίσω",NSMakeRect(27,_height-57,320,26),14,NO,.64,YES);
    [NSGraphicsContext restoreGraphicsState];
}
- (void)drawForm {
    [_hits removeAllObjects]; [self backdrop:nil]; RVBox(NSMakeRect(0,0,_width,_height),0,shade(.64));
    CGFloat x = _width/2-332, y = (_height-720)/2;
    BOOL remove = [_form isEqual:@"disconnect"];
    NSString *name = remove ? @"Αποσύνδεση από όλες τις πηγές;" : [_form isEqual:@"search"] ? @"Αναζήτηση" :
        [_form isEqual:@"playlist"] ? @"Ζωντανή TV" : [@"Σύνδεση με " stringByAppendingString:_form];
    RVText(name,NSMakeRect(x-30,y+103,724,60),37,YES,1,YES);
    for (NSUInteger i=0; i<_fields.count; i++) {
        RVText(_labels[i],NSMakeRect(x,y+176+98*i,664,26),18,NO,.78,NO);
        RVBox(NSMakeRect(x-12,y+205+98*i,688,52),12,[NSColor colorWithCalibratedWhite:.15 alpha:1]);
    }
    CGFloat b = y+235+_fields.count*98+50;
    NSRect button = NSMakeRect(_width/2-122,b,244,51);
    RVBox(button,25,RVWhite(.98));
    RVText(remove ? @"Αποσύνδεση" : _busy ? @"Περίμενε…" : @"Συνέχεια  ↵",NSInsetRect(button,6,11),21,YES,-1,YES);
    [self hit:button row:-1 index:0];
    RVText(@"Esc   Ακύρωση",NSMakeRect(x,b+68,664,26),17,NO,.72,YES);
    [self hit:NSMakeRect(x,b+60,664,40) row:-4 index:0];
}
- (void)drawVideo {
    if (now() >= _hud && !_paused && _ready) return;
    RVFade(NSMakeRect(0,_height-225,_width,225),90,0,.98);
    RVText(_playing[@"title"],NSMakeRect(55,_height-144,_width-110,50),30,YES,1,NO);
    NSRect bar = NSMakeRect(55,_height-89,_width-110,5);
    RVBox(bar,2,RVWhite(.22));
    if (self.duration > 0) { bar.size.width *= MIN(1,self.position/self.duration); RVBox(bar,2,RVWhite(.98)); }
    NSString *status = !_ready ? @"Φόρτωση…" : _paused ? @"Παύση" : [NSString stringWithFormat:@"%@   /   %@",RVTime(self.position),RVTime(self.duration)];
    RVText(status,NSMakeRect(55,_height-65,400,30),18,YES,.95,NO);
    RVText(@"←  10″  →       Space  Παύση       Esc  Πίσω",NSMakeRect(_width-475,_height-65,444,28),17,NO,.8,YES);
}
- (void)drawRect:(NSRect)dirty {
    [[NSColor clearColor] setFill]; NSRectFillUsingOperation(dirty,NSCompositeCopy);
    [_hits removeAllObjects];
    _scale = MIN(self.bounds.size.width/1280,self.bounds.size.height/720);
    if (_scale <= 0) return;
    _width = self.bounds.size.width/_scale; _height = self.bounds.size.height/_scale;
    NSAffineTransform *transform = [NSAffineTransform transform]; [transform scaleBy:_scale]; [transform concat];
    if (_player) [self drawVideo];
    else if (_form) [self drawForm];
    else {
        [self drawPage];
        if (_drawer || RVSample(_panel,now()) > 0) [self drawMenu];
        [self nextMotionFrame];
    }
    if (_notice.length) {
        RVBox(NSMakeRect(_width/2-480,23,960,60),26,shade(.93));
        RVText(_notice,NSMakeRect(_width/2-464,39,928,35),20,YES,1,YES);
    }
}
- (void)smokeTest:(NSString *)destination {
    [self prepare];
    _server = [[RVServer alloc] initWithSettings:@{}];
    [self home];
    NSCAssert(_drawer && _menu.count, @"first launch");
    [self choose:@"Plex"];
    NSCAssert(_fields.count == 2, @"manual setup");
    [self back];
    NSDictionary *sample = @{@"title":@"Η τελευταία προβολή",@"id":@"1",@"kind":@"movie",@"meta":@"Ταινία  ·  2026  ·  Δράμα",
        @"summary":@"Ένα θερινό σινεμά ανοίγει ξανά για μία μόνο νύχτα.",@"position":@1200,@"duration":@3600};
    [self display:@[RVShelf(@"Συνέχισε την παρακολούθηση",@[sample,action(@"Δεύτερος τίτλος",@"movie")]),
                    RVShelf(@"Βιβλιοθήκες",@[action(@"Ταινίες",@"library")])] title:homeTitle error:nil];
    NSBitmapImageRep *bitmap = [self bitmapImageRepForCachingDisplayInRect:self.bounds];
    [self cacheDisplayInRect:self.bounds toBitmapImageRep:bitmap];
    NSData *png = [bitmap representationUsingType:NSPNGFileType properties:@{}];
    NSCAssert([png writeToFile:destination atomically:YES] && png.length > 3000, @"render");
    [self moveX:0 y:1]; [self moveX:1 y:0]; [self activate];
    NSCAssert([_detail[@"title"] isEqual:@"Δεύτερος τίτλος"], @"focus and detail");
    [self back]; NSCAssert(_column == 1 && !_detail && _row == 0, @"restore focus");
    [self moveX:-1 y:0]; [self moveX:-1 y:0]; NSCAssert(_drawer, @"sidebar");
    [self shutdown]; NSLog(@"Smoke checks passed");
}
@end

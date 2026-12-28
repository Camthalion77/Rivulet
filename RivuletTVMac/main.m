// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
#import "TVView.h"

@interface TVWindow : NSWindow
@end
@implementation TVWindow
- (BOOL)canBecomeKeyWindow { return YES; }
- (BOOL)canBecomeMainWindow { return YES; }
@end

@interface App : NSObject <NSApplicationDelegate>
@property (nonatomic, strong) TVWindow *window;
@property (nonatomic, strong) TVView *screen;
@end

@implementation App
- (void)menus {
    NSMenu *bar = [NSMenu new];
    NSMenuItem *app = [bar addItemWithTitle:@"Rivulet TV" action:NULL keyEquivalent:@""];
    app.submenu = [[NSMenu alloc] initWithTitle:@"Rivulet TV"];
    [app.submenu addItemWithTitle:@"Απόκρυψη" action:@selector(hide:) keyEquivalent:@"h"];
    [app.submenu addItemWithTitle:@"Έξοδος" action:@selector(terminate:) keyEquivalent:@"q"];
    NSMenuItem *edit = [bar addItemWithTitle:@"Επεξεργασία" action:NULL keyEquivalent:@""];
    edit.submenu = [[NSMenu alloc] initWithTitle:@"Επεξεργασία"];
    [edit.submenu addItemWithTitle:@"Αποκοπή" action:@selector(cut:) keyEquivalent:@"x"];
    [edit.submenu addItemWithTitle:@"Αντιγραφή" action:@selector(copy:) keyEquivalent:@"c"];
    [edit.submenu addItemWithTitle:@"Επικόλληση" action:@selector(paste:) keyEquivalent:@"v"];
    [edit.submenu addItemWithTitle:@"Επιλογή όλων" action:@selector(selectAll:) keyEquivalent:@"a"];
    [NSApp setMainMenu:bar];
}

- (void)buildWindow:(NSRect)rect {
    self.window = [[TVWindow alloc] initWithContentRect:rect styleMask:NSBorderlessWindowMask backing:NSBackingStoreBuffered defer:NO];
    self.window.backgroundColor = [NSColor blackColor];
    self.window.releasedWhenClosed = NO;
    self.window.title = @"Rivulet TV";
    NSView *root = self.window.contentView;
    NSView *video = [[NSView alloc] initWithFrame:root.bounds];
    video.wantsLayer = YES;
    video.autoresizingMask = NSViewWidthSizable|NSViewHeightSizable;
    [root addSubview:video];
    self.screen = [[TVView alloc] initWithFrame:root.bounds];
    self.screen.videoHost = video; self.screen.wantsLayer = YES;
    self.screen.autoresizingMask = video.autoresizingMask;
    [root addSubview:self.screen];
    [self.window makeFirstResponder:self.screen];
}
- (void)applicationDidFinishLaunching:(NSNotification *)note {
    [self menus];
    [NSApp setPresentationOptions:NSApplicationPresentationAutoHideDock|NSApplicationPresentationAutoHideMenuBar];
    [self buildWindow:[NSScreen mainScreen].frame];
    [self.window makeKeyAndOrderFront:nil];
    [NSApp activateIgnoringOtherApps:YES];
    [self.screen start];
}
- (void)applicationDidChangeScreenParameters:(NSNotification *)note {
    [self.window setFrame:(self.window.screen ?: [NSScreen mainScreen]).frame display:YES];
}
- (void)applicationWillTerminate:(NSNotification *)note { [self.screen shutdown]; }
@end

int main(int argc, const char *argv[]) {
    @autoreleasepool {
        [NSApplication sharedApplication];
        [NSApp setActivationPolicy:NSApplicationActivationPolicyRegular];
        __attribute__((objc_precise_lifetime)) App *app = [App new];
        if (argc == 3 && !strcmp(argv[1],"--smoke")) {
            [app buildWindow:NSMakeRect(0,0,1280,720)];
            [app.screen smokeTest:[NSString stringWithUTF8String:argv[2]]];
            return 0;
        }
        [(NSApplication *)NSApp setDelegate:app];
        [NSApp run];
    }
    return 0;
}

// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
#import <Cocoa/Cocoa.h>

@interface TVView : NSView <NSTextFieldDelegate>
@property (nonatomic, weak) NSView *videoHost;
- (void)start;
- (void)shutdown;
- (void)smokeTest:(NSString *)destination;
@end

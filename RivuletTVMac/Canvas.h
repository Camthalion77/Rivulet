// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
#import <Cocoa/Cocoa.h>

NSColor *RVWhite(CGFloat opacity);
void RVBox(NSRect rect, CGFloat radius, NSColor *color);
void RVText(NSString *text, NSRect bounds, CGFloat size, BOOL bold, CGFloat opacity, BOOL center);
void RVFade(NSRect rect, CGFloat angle, CGFloat start, CGFloat end);
void RVImage(NSImage *image, NSRect rect, CGFloat radius, BOOL fit);
void RVPlayGlyph(NSPoint at, CGFloat size, NSColor *color);
void RVHomeGlyph(NSPoint at, CGFloat size);

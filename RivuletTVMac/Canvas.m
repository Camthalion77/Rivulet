// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
#import "Canvas.h"

NSColor *RVWhite(CGFloat opacity) {
    return [NSColor colorWithCalibratedWhite:1 alpha:opacity];
}
void RVBox(NSRect r, CGFloat radius, NSColor *color) {
    [color setFill];
    [[NSBezierPath bezierPathWithRoundedRect:r xRadius:radius yRadius:radius] fill];
}
void RVText(NSString *text, NSRect rect, CGFloat size, BOOL bold, CGFloat opacity, BOOL center) {
    if (!text.length || rect.size.width <= 0) return;
    NSMutableParagraphStyle *style = [[NSMutableParagraphStyle alloc] init];
    style.alignment = center ? NSCenterTextAlignment : NSLeftTextAlignment;
    style.lineBreakMode = rect.size.height > 1.8*size ? NSLineBreakByWordWrapping : NSLineBreakByTruncatingTail;
    NSFont *font = bold ? [NSFont boldSystemFontOfSize:size] : [NSFont systemFontOfSize:size];
    [text drawWithRect:rect options:NSStringDrawingUsesLineFragmentOrigin|NSStringDrawingTruncatesLastVisibleLine
             attributes:@{NSFontAttributeName:font,NSForegroundColorAttributeName:opacity < 0 ? [NSColor blackColor] : RVWhite(opacity),
                          NSParagraphStyleAttributeName:style} context:nil];
}
void RVFade(NSRect r, CGFloat angle, CGFloat start, CGFloat end) {
    NSColor *a = [NSColor colorWithCalibratedWhite:0 alpha:start], *b = [NSColor colorWithCalibratedWhite:0 alpha:end];
    [[[NSGradient alloc] initWithStartingColor:a endingColor:b] drawInRect:r angle:angle];
}
void RVImage(NSImage *image, NSRect rect, CGFloat radius, BOOL fit) {
    if (!image || image.size.width <= 0 || image.size.height <= 0) return;
    [NSGraphicsContext saveGraphicsState];
    [[NSBezierPath bezierPathWithRoundedRect:rect xRadius:radius yRadius:radius] addClip];
    CGFloat sx = rect.size.width/image.size.width, sy = rect.size.height/image.size.height;
    CGFloat scale = fit ? MIN(sx,sy) : MAX(sx,sy);
    CGFloat w = image.size.width*scale, h = image.size.height*scale;
    [image drawInRect:NSMakeRect(NSMidX(rect)-w/2,NSMidY(rect)-h/2,w,h) fromRect:NSZeroRect
            operation:NSCompositeSourceOver fraction:1 respectFlipped:YES hints:nil];
    [NSGraphicsContext restoreGraphicsState];
}
void RVPlayGlyph(NSPoint p, CGFloat size, NSColor *color) {
    NSBezierPath *path = [NSBezierPath bezierPath];
    [path moveToPoint:NSMakePoint(p.x-size*.36,p.y-size*.5)];
    [path lineToPoint:NSMakePoint(p.x+size*.5,p.y)];
    [path lineToPoint:NSMakePoint(p.x-size*.36,p.y+size*.5)];
    [path closePath]; [color setFill]; [path fill];
}
void RVHomeGlyph(NSPoint p, CGFloat size) {
    NSBezierPath *path = [NSBezierPath bezierPath];
    [path moveToPoint:NSMakePoint(p.x-size*.5,p.y)];
    [path lineToPoint:NSMakePoint(p.x,p.y-size*.45)];
    [path lineToPoint:NSMakePoint(p.x+size*.5,p.y)];
    path.lineWidth = 2.5;
    [RVWhite(1) setStroke]; [path stroke];
    RVBox(NSMakeRect(p.x-size*.32,p.y-size*.04,size*.64,size*.48),1,RVWhite(1));
    RVBox(NSMakeRect(p.x-size*.1,p.y+size*.17,size*.2,size*.28),0,[NSColor darkGrayColor]);
}

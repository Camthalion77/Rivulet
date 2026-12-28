// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
#import <Foundation/Foundation.h>

NSString *RVString(id value);
NSString *RVTrim(NSString *value);
NSString *RVEscape(NSString *value);
NSString *RVQuery(NSDictionary *fields);
NSURL *RVWebURL(NSString *value);
NSString *RVPartPath(NSString *key);
NSArray *RVPlaylist(NSData *data, NSURL *base);
NSArray *RVPlexItems(NSDictionary *container);
NSArray *RVMediaBrowserItems(NSArray *items);
NSDictionary *RVShelf(NSString *name, NSArray *items);
BOOL RVFolder(NSDictionary *item);
NSString *RVTime(double seconds);

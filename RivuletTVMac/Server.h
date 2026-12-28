// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
#import "Catalog.h"

typedef void (^RVReply)(id value, NSString *error);
NSDictionary *RVReadSettings(void);
BOOL RVSaveSettings(NSDictionary *settings);
NSString *RVDevice(void);

@interface RVServer : NSObject <NSURLSessionTaskDelegate>
@property (nonatomic, copy) NSDictionary *settings;
@property (nonatomic, readonly) BOOL plex;
- (instancetype)initWithSettings:(NSDictionary *)settings;
- (void)close;
- (void)pin:(NSString *)pin reply:(RVReply)reply;
- (void)serversForToken:(NSString *)token reply:(RVReply)reply;
- (void)login:(NSString *)username password:(NSString *)password reply:(RVReply)reply;
- (void)home:(RVReply)reply;
- (void)list:(NSDictionary *)scope start:(NSUInteger)start reply:(RVReply)reply;
- (void)channels:(RVReply)reply;
- (void)image:(NSDictionary *)item hero:(BOOL)hero reply:(RVReply)reply;
- (NSURL *)stream:(NSDictionary *)item session:(NSString *)session transcode:(BOOL)transcode;
- (void)report:(NSDictionary *)item session:(NSString *)session time:(double)seconds state:(NSString *)state;
@end

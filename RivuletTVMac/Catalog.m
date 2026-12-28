// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
#import "Catalog.h"
#import <math.h>

NSString *RVString(id value) {
    if ([value isKindOfClass:[NSString class]]) return value;
    return [value isKindOfClass:[NSNumber class]] ? [value stringValue] : @"";
}

NSString *RVTrim(NSString *value) {
    return [RVString(value) stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];
}

NSString *RVEscape(NSString *value) {
    NSCharacterSet *safe = [NSCharacterSet characterSetWithCharactersInString:
        @"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"];
    return [RVString(value) stringByAddingPercentEncodingWithAllowedCharacters:safe];
}

NSString *RVQuery(NSDictionary *fields) {
    NSMutableArray *pairs = [NSMutableArray array];
    for (NSString *key in [fields.allKeys sortedArrayUsingSelector:@selector(compare:)]) {
        [pairs addObject:[NSString stringWithFormat:@"%@=%@", RVEscape(key), RVEscape(fields[key])]];
    }
    return [pairs componentsJoinedByString:@"&"];
}

NSURL *RVWebURL(NSString *value) {
    NSURL *url = [NSURL URLWithString:RVTrim(value)];
    NSString *scheme = url.scheme.lowercaseString;
    if (!url.host.length || url.user || url.password || url.fragment ||
        !([scheme isEqual:@"https"] || [scheme isEqual:@"http"])) return nil;
    return url;
}

// Mirror RivuletCore/Plex/PlexPartKey.swift without NSURLQueryItem (10.10+).
NSString *RVPartPath(NSString *key) {
    if (![key hasPrefix:@"/"] || [key hasPrefix:@"//"] || [key rangeOfString:@"#"].location != NSNotFound) return nil;
    NSRange delimiter = [key rangeOfString:@"%3F" options:NSCaseInsensitiveSearch];
    if (delimiter.location != NSNotFound && [key rangeOfString:@"?"].location == NSNotFound)
        return [key stringByReplacingCharactersInRange:delimiter withString:@"?"];
    return key;
}

NSString *RVTime(double seconds) {
    NSInteger t = isfinite(seconds) && seconds > 0 && seconds < 1e9 ? (NSInteger)seconds : 0;
    if (t >= 3600) return [NSString stringWithFormat:@"%ld:%02ld:%02ld", (long)t/3600, (long)(t/60)%60, (long)t%60];
    return [NSString stringWithFormat:@"%ld:%02ld", (long)t/60, (long)t%60];
}

NSDictionary *RVShelf(NSString *name, NSArray *items) {
    return @{@"name":name, @"items":items};
}

BOOL RVFolder(NSDictionary *item) {
    return [@[@"show",@"season",@"artist",@"album",@"folder",@"boxset",@"series",@"musicartist",@"musicalbum",@"collectionfolder",@"playlist"] containsObject:RVString(item[@"kind"])];
}

static NSString *attribute(NSString *line, NSString *name) {
    NSRange r = [line rangeOfString:[name stringByAppendingString:@"=\""] options:NSCaseInsensitiveSearch];
    if (r.location == NSNotFound) return @"";
    NSString *tail = [line substringFromIndex:NSMaxRange(r)];
    return [tail componentsSeparatedByString:@"\""].firstObject;
}

// The playlist can name channels, but must never trigger reads of local files.
NSArray *RVPlaylist(NSData *data, NSURL *base) {
    NSString *text = [[NSString alloc] initWithData:data encoding:NSUTF8StringEncoding];
    if (!text) text = [[NSString alloc] initWithData:data encoding:NSISOLatin1StringEncoding];
    NSMutableArray *result = [NSMutableArray array];
    NSString *name = @"", *logo = @"", *group = @"";
    BOOL extended = NO;
    for (NSString *raw in [text componentsSeparatedByCharactersInSet:[NSCharacterSet newlineCharacterSet]]) {
        NSString *s = RVTrim([raw stringByReplacingOccurrencesOfString:@"\uFEFF" withString:@""]);
        if (!s.length) continue;
        if ([s hasPrefix:@"#EXTM3U"]) { extended = YES; continue; }
        if ([s hasPrefix:@"#EXT-X-"]) { // A single HLS feed, never a list of its segments.
            return base ? @[@{@"kind":@"live", @"title":base.host, @"stream":base.absoluteString}] : @[];
        }
        if ([s hasPrefix:@"#EXTINF:"]) {
            BOOL quote = NO;
            name = @"";
            for (NSUInteger i=0; i<s.length; i++) {
                unichar c = [s characterAtIndex:i];
                if (c == '"') quote = !quote;
                if (c == ',' && !quote) { name = RVTrim([s substringFromIndex:i+1]); break; }
            }
            if (!name.length) name = attribute(s, @"tvg-name");
            logo = attribute(s, @"tvg-logo");
            group = attribute(s, @"group-title");
        } else if (![s hasPrefix:@"#"]) {
            NSURL *url = extended ? RVWebURL([[[NSURL URLWithString:s relativeToURL:base] absoluteURL] absoluteString]) : RVWebURL(s);
            if (url) {
                [result addObject:@{@"kind":@"live", @"title":name.length ? name : url.lastPathComponent.length ? url.lastPathComponent : url.host,
                    @"stream":url.absoluteString, @"thumb":RVWebURL(logo).absoluteString ?: @"", @"meta":group}];
            }
            name = logo = group = @"";
        }
    }
    return result;
}

static NSArray *array(id value) {
    return [value isKindOfClass:[NSArray class]] ? value : @[];
}

static NSString *metadata(NSString *type, id year, id rating, double duration, NSArray *genres) {
    NSDictionary *names = @{@"movie":@"Ταινία", @"episode":@"Επεισόδιο", @"show":@"Σειρά", @"series":@"Σειρά",
        @"season":@"Κύκλος", @"artist":@"Καλλιτέχνης", @"album":@"Άλμπουμ", @"track":@"Μουσική", @"audio":@"Μουσική"};
    NSMutableArray *parts = [NSMutableArray array];
    if (names[type]) [parts addObject:names[type]];
    for (id part in @[RVString(year), RVString(genres.firstObject), RVString(rating)]) if ([part length]) [parts addObject:part];
    if (duration >= 60) [parts addObject:[NSString stringWithFormat:@"%.0f′",duration/60]];
    return [parts componentsJoinedByString:@"  ·  "];
}

static NSString *subtitle(NSString *series, id season, id episode, NSString *title) {
    if (!series.length) return title;
    return [NSString stringWithFormat:@"%@   %02ld×%02ld  %@",series,(long)RVString(season).integerValue,(long)RVString(episode).integerValue,title];
}

// Keep IDs and paths separate. Only the server adapter may attach credentials.
NSArray *RVPlexItems(NSDictionary *container) {
    NSMutableArray *result = [NSMutableArray array];
    for (NSDictionary *raw in array(container[@"Metadata"])) {
        if (![raw isKindOfClass:[NSDictionary class]]) continue;
        NSString *kind = RVString(raw[@"type"]), *key = RVString(raw[@"ratingKey"]);
        if (!key.length || !RVTrim(raw[@"title"]).length || [kind isEqual:@"photo"]) continue;
        double duration = RVString(raw[@"duration"]).doubleValue/1000;
        NSString *title = RVString(raw[@"title"]);
        if ([kind isEqual:@"episode"]) title = subtitle(RVString(raw[@"grandparentTitle"]),raw[@"parentIndex"],raw[@"index"],title);
        NSDictionary *media = array(raw[@"Media"]).firstObject;
        if (![media isKindOfClass:[NSDictionary class]]) media = nil;
        NSDictionary *part = array(media[@"Part"]).firstObject;
        NSDictionary *genre = array(raw[@"Genre"]).firstObject;
        NSString *art = RVString(raw[@"art"]), *thumb = RVString(raw[@"thumb"]);
        if (!art.length) art = RVString(raw[@"grandparentArt"]);
        [result addObject:@{@"kind":kind, @"id":key, @"title":title, @"summary":RVString(raw[@"summary"]),
            @"meta":metadata(kind,raw[@"year"],raw[@"contentRating"],duration,
                [genre isKindOfClass:[NSDictionary class]] ? @[RVString(genre[@"tag"])] : @[]),
            @"art":art.length ? art : thumb, @"thumb":thumb.length ? thumb : art,
            @"duration":@(duration), @"position":@(RVString(raw[@"viewOffset"]).doubleValue/1000),
            @"part":[part isKindOfClass:[NSDictionary class]] ? RVPartPath(RVString(part[@"key"])) ?: @"" : @"",
            @"container":RVString(media[@"container"]), @"codec":RVString(media[@"videoCodec"])}];
    }
    return result;
}

// Both servers expose the MediaBrowser item envelope. Timestamps are 100 ns ticks.
NSArray *RVMediaBrowserItems(NSArray *items) {
    NSMutableArray *result = [NSMutableArray array];
    for (NSDictionary *raw in array(items)) {
        if (![raw isKindOfClass:[NSDictionary class]]) continue;
        NSString *key = RVString(raw[@"Id"]), *title = RVString(raw[@"Name"]), *kind = RVString(raw[@"Type"]).lowercaseString;
        if (!key.length || !title.length || [kind isEqual:@"photo"]) continue;
        if ([kind isEqual:@"episode"]) title = subtitle(RVString(raw[@"SeriesName"]),raw[@"ParentIndexNumber"],raw[@"IndexNumber"],title);
        double duration = RVString(raw[@"RunTimeTicks"]).doubleValue/1e7;
        NSDictionary *state = [raw[@"UserData"] isKindOfClass:[NSDictionary class]] ? raw[@"UserData"] : nil;
        NSString *path = [NSString stringWithFormat:@"/Items/%@/Images/", RVEscape(key)];
        NSString *thumb = [path stringByAppendingString:@"Primary"];
        NSString *backdrop = [path stringByAppendingString:@"Backdrop/0"];
        if (!array(raw[@"BackdropImageTags"]).count) {
            NSString *parent = RVString(raw[@"ParentBackdropItemId"]);
            backdrop = parent.length ? [NSString stringWithFormat:@"/Items/%@/Images/Backdrop/0",RVEscape(parent)] : thumb;
        }
        [result addObject:@{@"kind":kind, @"id":key, @"title":title, @"summary":RVString(raw[@"Overview"]),
            @"meta":metadata(kind,raw[@"ProductionYear"],raw[@"OfficialRating"],duration,array(raw[@"Genres"])),
            @"thumb":thumb, @"art":backdrop, @"duration":@(duration),
            @"position":@(RVString(state[@"PlaybackPositionTicks"]).doubleValue/1e7)}];
    }
    return result;
}

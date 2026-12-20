package com.linkforge.analytics;

import java.time.Instant;

record ClickEventData(long urlId, Instant clickedAt, String referrerDomain, String browser,
                      String operatingSystem, String deviceType) {}

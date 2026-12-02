/*
 *    Copyright 2018-2021 Prebid.org, Inc.
 *
 *    Licensed under the Apache License, Version 2.0 (the "License");
 *    you may not use this file except in compliance with the License.
 *    You may obtain a copy of the License at
 *
 *        http://www.apache.org/licenses/LICENSE-2.0
 *
 *    Unless required by applicable law or agreed to in writing, software
 *    distributed under the License is distributed on an "AS IS" BASIS,
 *    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *    See the License for the specific language governing permissions and
 *    limitations under the License.
 */

package org.prebid.mobile.rendering.video.vast;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;

public class Tracking extends VASTParserBase {

    private String event;
    private String offset;
    private String value;

    public Tracking(XmlPullParser p) throws XmlPullParserException, IOException {
        event = p.getAttributeValue(null, "event");
        offset = p.getAttributeValue(null, "offset");
        value = readText(p);
    }

    public String getEvent() {
        return event;
    }

    public void setEvent(String event) {
        this.event = event;
    }

    /**
     * @return the {@code offset} attribute of a {@code progress} event: a time or a percentage of the creative's
     * duration (see {@link VastTimeOffset}), or null
     */
    public String getOffset() {
        return offset;
    }

    public String getValue() {
        return value;
	}
}

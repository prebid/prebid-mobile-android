/*
 *    Copyright 2018-2026 Prebid.org, Inc.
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

package org.prebid.mobile.rendering.networking.tracking;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPausedAsyncTask;

import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 19)
public class ServerConnectionTest {

    private final List<Runnable> requests = new ArrayList<>();

    @Before
    public void setUp() {
        ShadowPausedAsyncTask.overrideExecutor(requests::add);
    }

    // R17 in #1094: a native bid without nurl sent a request to an empty URL on every load.
    @Test
    public void fireAndForgetWithoutUrl_sendsNothing() {
        ServerConnection.fireAndForget(null);
        ServerConnection.fireAndForget("");

        assertTrue(requests.isEmpty());
    }

    @Test
    public void fireAndForgetImpressionUrlWithoutUrl_sendsNothing() {
        ServerConnection.fireAndForgetImpressionUrl(null);
        ServerConnection.fireAndForgetImpressionUrl("");

        assertTrue(requests.isEmpty());
    }

    @Test
    public void fireAndForgetImpressionUrlWithUrl_sendsIt() {
        ServerConnection.fireAndForgetImpressionUrl("https://example.com/impression");

        assertEquals(1, requests.size());
    }

    @Test
    public void fireAndForgetWithUrl_sendsIt() {
        ServerConnection.fireAndForget("https://example.com/win");

        assertEquals(1, requests.size());
    }
}

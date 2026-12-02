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
import java.util.ArrayList;

public class VAST extends VASTParserBase {

	private final static String VAST_START = "VAST";
	private final static String VAST_ERROR = "Error";
	private final static String VAST_AD = "Ad";

	private final ArrayList<Error> errors = new ArrayList<>();
	private ArrayList<Ad> ads;

	private String version;

	public VAST(XmlPullParser p) throws XmlPullParserException, IOException {

		p.require(XmlPullParser.START_TAG, null, VAST_START);

		version = p.getAttributeValue(null, "version");

		while (p.next() != XmlPullParser.END_TAG)
		{
			if (p.getEventType() != XmlPullParser.START_TAG)
			{
				continue;
			}
			String name = p.getName();
			if (name != null && name.equals(VAST_ERROR))
			{
				p.require(XmlPullParser.START_TAG, null, VAST_ERROR);
				errors.add(new Error(p));
				p.require(XmlPullParser.END_TAG, null, VAST_ERROR);
			}
			else if (name != null && name.equals(VAST_AD))
			{

				if (ads == null) {
					ads = new ArrayList<>();
				}

				p.require(XmlPullParser.START_TAG, null, VAST_AD);
				ads.add(new Ad(p));
				p.require(XmlPullParser.END_TAG, null, VAST_AD);
			}
			else
			{
				skip(p);
			}
		}
	}

	/**
	 * @return the last {@code <Error>} element, or null. VAST 4.3 allows several, see {@link #getErrors()}.
	 */
	public Error getError() {
		return errors.isEmpty() ? null : errors.get(errors.size() - 1);
	}

	/**
	 * @return every {@code <VAST>}-level {@code <Error>} element, in document order. VAST 4.3, section 3.2
	 * allows more than one.
	 */
	public ArrayList<Error> getErrors() {
		return errors;
	}

    public ArrayList<Ad> getAds() {
		return ads;
    }

    public String getVersion() {
		return version;
    }
}

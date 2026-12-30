package dev.aicaller.app;

/** Everything you must change for your own business. Passwords do not belong here: type the service password in the app. */
final class Config {
    static final String SERVICE = "https://YOUR-PROJECT.vercel.app"; // no slash at the end
    static final String BUSINESS = "My Business"; // keep it short, it is in the SMS
    static final String OFFICE_PHONE = ""; // spoken of in fallback messages; may stay empty
    static final String OWN_NUMBER = ""; // last 10 digits of your own phone, so your test calls stay out of the emails

    static final String COUNTRY_CODE = "91";
    static final String LOCAL_MOBILE = "[6-9][0-9]{9}"; // a mobile number without country code; this one is for India

    static final long ANSWER_AFTER_MS = 4 * 3300; // 4 rings of 3.3 seconds, so a person can answer first

    private Config() {}
}

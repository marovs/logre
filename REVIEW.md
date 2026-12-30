# What to look for in a review

Logre decides how much a real dog eats, and two people use it offline. Look for these first.

**Feeding**
- A changed number, equation or limit without a reference case and its source
- Other amounts than the last release for any dog, without raising `SAME_FOOD_SINCE` and `sameFoodSince()` in the rules. Phones with the old app would then show other amounts
- Food that could go down because of a puppy's lower weight, without a person confirming it
- A real dog's data or breed-specific values in code, defaults or tests

**Shared data**
- A write that can erase someone else's data: whole-document `set`, whole-map updates, or a plan stored instead of calculated
- A hard delete
- A log treated as saved because `waitForPendingWrites` finished. It also finishes when the server refuses the write
- Changed `firestore.rules` without a test that fails when the new protection is removed

**Structure**
- Android or Firebase imports in `:domain`
- Time read from the system clock instead of the injected `Clock`, or a day taken from the phone's time zone instead of the household's
- Something that changes what is due without setting the reminders again

**Everything else**
- Text missing in Norwegian or English
- A committed secret, key or `google-services.json`

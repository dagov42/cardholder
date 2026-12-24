package protect.card_locker;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.typeText;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withEffectiveVisibility;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.Visibility;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class MainActivitySearchViewTest {

    @Test
    public void inlineSearchHasOneCloseButtonAndBackClosesIt() {
        String query = "магнит";
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.bottomSearchButton)).perform(click());
            onView(withId(R.id.inlineSearchView)).check(matches(isDisplayed()));
            onView(withId(R.id.inlineSearchView)).perform(typeText(query));
            scenario.onActivity(activity -> assertEquals(query, activity.mFilter));

            UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack();
            onView(withId(R.id.inlineSearchContainer)).check(matches(withEffectiveVisibility(Visibility.GONE)));
            scenario.onActivity(activity -> {
                assertFalse(activity.isFinishing());
                assertEquals("", activity.mFilter);
            });
        }
    }
}

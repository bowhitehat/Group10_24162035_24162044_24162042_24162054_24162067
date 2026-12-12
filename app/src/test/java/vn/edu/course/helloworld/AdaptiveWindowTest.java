package vn.edu.course.helloworld;

import org.junit.Test;
import static org.junit.Assert.*;

public class AdaptiveWindowTest {
    @Test public void classifiesResizedWindowsAtExactBreakpoints() {
        assertEquals(AdaptiveWindow.Width.COMPACT,AdaptiveWindow.classify(599.9f));
        assertEquals(AdaptiveWindow.Width.MEDIUM,AdaptiveWindow.classify(600));
        assertEquals(AdaptiveWindow.Width.MEDIUM,AdaptiveWindow.classify(839.9f));
        assertEquals(AdaptiveWindow.Width.EXPANDED,AdaptiveWindow.classify(840));
        assertEquals(AdaptiveWindow.Width.COMPACT,AdaptiveWindow.classify(360));
    }
    @Test public void preservesPhoneAndCapsWideFormsAtDifferentDensities() {
        assertEquals(1080,AdaptiveWindow.columnWidth(1080,3,560));
        assertEquals(1120,AdaptiveWindow.columnWidth(1600,2,560));
        assertEquals(840,AdaptiveWindow.columnWidth(900,1.5f,560));
    }
}

package vn.edu.course.helloworld;

import org.junit.Test;
import java.util.Locale;
import static org.junit.Assert.assertEquals;

public class LocationMessageTest {
    @Test public void mapLinkKeepsDecimalDotsAcrossLocales() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMANY);
            assertEquals("https://www.google.com/maps?q=10.750000,106.500000",
                    LocationMessage.mapLink(10.75, 106.5));
        } finally { Locale.setDefault(previous); }
    }
    @Test(expected = IllegalArgumentException.class)
    public void rejectsInvalidLatitude() { LocationMessage.mapLink(91, 0); }
    @Test(expected = IllegalArgumentException.class)
    public void rejectsNonFiniteCoordinate() { LocationMessage.mapLink(0, Double.NaN); }
}

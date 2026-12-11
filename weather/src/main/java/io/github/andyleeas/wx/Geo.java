package io.github.andyleeas.wx;

/** 距離與 Web Mercator 圖磚座標。 */
final class Geo {
    private Geo() {}

    static double km(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371.0;
        double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    /** 台灣與離島大致範圍（含金門、馬祖）。 */
    static boolean inTaiwan(double lat, double lon) {
        return lat > 21.7 && lat < 26.5 && lon > 118.0 && lon < 122.2;
    }
}

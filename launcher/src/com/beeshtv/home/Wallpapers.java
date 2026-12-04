package com.beeshtv.home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The photos behind Home: forty built into the app (assets/wallpapers; planes in flight, mountains
 * at dusk, Mt Fuji, Japan at night, autumn), one of which you pick under Settings → Wallpaper. Nothing is downloaded and nothing
 * changes by itself. Credits in WALLPAPER-CREDITS.md.
 */
final class Wallpapers {
    private Wallpapers() { }

    /** Name and file, in the order Settings steps through them. */
    private static final String[][] ALL = {
            {"Landscape", "landscape.jpg"},
            {"Emirates A380 Climb", "emirates-a380-climb.jpg"},
            {"Fuji Pagoda", "fuji-pagoda.jpg"},
            {"Into the Sun", "into-the-sun.jpg"},
            {"Pink Peaks", "pink-peaks.jpg"},
            {"Meguro Sakura Night", "meguro-sakura-night.jpg"},
            {"Yosemite Valley", "yosemite-valley.jpg"},
            {"Lufthansa A380", "lufthansa-a380.jpg"},
            {"Fuji Red Maple", "fuji-red-maple.jpg"},
            {"Jumbo Sunset", "jumbo-sunset.jpg"},
            {"Purple Alpenglow", "purple-alpenglow.jpg"},
            {"Sakura Street at Dusk", "sakura-street-dusk.jpg"},
            {"Emirates A380 Clouds", "emirates-a380-clouds.jpg"},
            {"Half Dome", "half-dome.jpg"},
            {"Sunset Wing", "sunset-wing.jpg"},
            {"Fuji Pagoda Sunrise", "fuji-pagoda-sunrise.jpg"},
            {"Lufthansa over the Alps", "lufthansa-over-the-alps.jpg"},
            {"Maroon Bells", "maroon-bells.jpg"},
            {"Emirates A380 Dusk", "emirates-a380-dusk.jpg"},
            {"Sakura City Lights", "sakura-city-lights.jpg"},
            {"Qantas A380", "qantas-a380.jpg"},
            {"Mountain Sunset", "mountain-sunset.jpg"},
            {"Sunset Clouds Flight", "sunset-clouds-flight.jpg"},
            {"Fuji Autumn", "fuji-autumn.jpg"},
            {"Lufthansa A380 Close", "lufthansa-a380-close.jpg"},
            {"Autumn Lake", "autumn-lake.jpg"},
            {"Emirates Golden Hour", "emirates-golden-hour.jpg"},
            {"Lantern Alley", "lantern-alley.jpg"},
            {"Lufthansa 747", "lufthansa-747.jpg"},
            {"Alpenglow", "alpenglow.jpg"},
            {"Over the Mountains", "over-the-mountains.jpg"},
            {"Sea Stack", "sea-stack.jpg"},
            {"Blue Hour", "blue-hour.jpg"},
            {"Waterfall", "waterfall.jpg"},
            {"Autumn Hills", "autumn-hills.jpg"},
            {"Alpine Dusk", "alpine-dusk.jpg"},
            {"Milky Way Valley", "milky-way-valley.jpg"},
            {"Autumn Valley", "autumn-valley.jpg"},
            {"Pink Dusk", "pink-dusk.jpg"},
            {"Snowy Peaks", "snowy-peaks.jpg"},
    };

    /** The photos that are in this build, as {name, key}. */
    static List<String[]> available(Context c) {
        List<String[]> out = new ArrayList<>();
        for (String[] w : ALL) {
            String key = "asset:wallpapers/" + w[1];
            if (exists(c, key)) out.add(new String[]{w[0], key});
        }
        return out;
    }

    /** The chosen photo, as {name, key}; the first there is if the choice isn't in this build. */
    static String[] chosen(Context c, Prefs prefs) {
        List<String[]> all = available(c);
        if (all.isEmpty()) return null;
        return all.get(Math.floorMod(prefs.wallpaper(), all.size()));
    }

    static Bitmap decode(Context c, String key) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.RGB_565;
        try (InputStream in = c.getAssets().open(key.substring("asset:".length()))) {
            return BitmapFactory.decodeStream(in, null, o);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static boolean exists(Context c, String key) {
        if (key == null || !key.startsWith("asset:")) return false;
        try (InputStream in = c.getAssets().open(key.substring("asset:".length()))) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}

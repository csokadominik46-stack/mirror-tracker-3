package com.example.mod;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * How long the payload takes to arrive, learned from /flight <blocks> <time>.
 * One point: time grows in proportion to the distance (50 blocks = 20 s -> 200 blocks = 80 s).
 * More points: straight lines between the points for better accuracy.
 */
public final class FlightModel {
    private final TreeMap<Double, Double> points = new TreeMap<>();

    public void put(double blocks, double seconds) {
        points.put(blocks, seconds);
    }

    public void clear() {
        points.clear();
    }

    public boolean isEmpty() {
        return points.isEmpty();
    }

    public List<double[]> points() {
        List<double[]> list = new ArrayList<>();
        for (Map.Entry<Double, Double> e : points.entrySet()) {
            list.add(new double[]{e.getKey(), e.getValue()});
        }
        return list;
    }

    /** Estimated flight time in seconds. Call only when not empty. */
    public double estimateSeconds(double blocks) {
        Map.Entry<Double, Double> first = points.firstEntry();
        if (points.size() == 1 || blocks <= first.getKey()) {
            return Math.max(0.0, blocks * first.getValue() / first.getKey());
        }
        Map.Entry<Double, Double> lower = points.floorEntry(blocks);
        Map.Entry<Double, Double> higher = points.ceilingEntry(blocks);
        if (higher == null) {
            Map.Entry<Double, Double> last = points.lastEntry();
            Map.Entry<Double, Double> prev = points.lowerEntry(last.getKey());
            double slope = (last.getValue() - prev.getValue()) / (last.getKey() - prev.getKey());
            return Math.max(0.0, last.getValue() + slope * (blocks - last.getKey()));
        }
        if (lower.getKey().equals(higher.getKey())) return lower.getValue();
        double t = (blocks - lower.getKey()) / (higher.getKey() - lower.getKey());
        return lower.getValue() + t * (higher.getValue() - lower.getValue());
    }

    public String serialize() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Double, Double> e : points.entrySet()) {
            if (sb.length() > 0) sb.append(';');
            sb.append(String.format(Locale.ROOT, "%s:%s", e.getKey(), e.getValue()));
        }
        return sb.toString();
    }

    public static FlightModel deserialize(String text) {
        FlightModel model = new FlightModel();
        if (text == null || text.isBlank()) return model;
        for (String pair : text.split(";")) {
            String[] parts = pair.split(":");
            if (parts.length != 2) continue;
            try {
                double blocks = Double.parseDouble(parts[0]);
                double seconds = Double.parseDouble(parts[1]);
                if (blocks > 0 && seconds > 0) model.put(blocks, seconds);
            } catch (NumberFormatException ignored) {
                // skip a broken entry
            }
        }
        return model;
    }
}

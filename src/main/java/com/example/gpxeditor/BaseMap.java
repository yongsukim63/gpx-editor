package com.example.gpxeditor;

/** 바탕에 까는 지도. 인터넷에서 받는 {@link MapSource}와 PC에 있는 {@link MapsforgeMap}이 있다. */
interface BaseMap {
    String label();

    String credit();

    /** 이보다 확대하면 타일을 늘려 보여 준다. */
    int maxZoom();

    /** 그 타일에 지도가 있는지. */
    default boolean covers(int z, int x, int y) {
        return true;
    }
}

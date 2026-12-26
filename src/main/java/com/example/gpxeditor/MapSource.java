package com.example.gpxeditor;

/** 배경 지도. API 키가 필요 없는 곳만 쓴다. */
enum MapSource {
    /** 화면에 보이는 만큼만 받아야 한다. https://operations.osmfoundation.org/policies/tiles/ */
    OSM("기본 지도", "https://tile.openstreetmap.org/{z}/{x}/{y}.png", 19, true, "© OpenStreetMap 기여자"),
    TOPO("등산 지도(등고선)", "https://a.tile.opentopomap.org/{z}/{x}/{y}.png", 17, true,
            "© OpenStreetMap 기여자, SRTM | 지도: © OpenTopoMap (CC-BY-SA)"),
    /** 이용 약관에 따라 디스크에 보관하지 않는다. */
    SATELLITE("위성사진", "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}?blankTile=false",
            19, false, "Powered by Esri | Source: Esri, Vantor, Earthstar Geographics, and the GIS User Community");

    final String label;
    final String url;
    final int maxZoom;
    final boolean storable;
    final String credit;

    MapSource(String label, String url, int maxZoom, boolean storable, String credit) {
        this.label = label;
        this.url = url;
        this.maxZoom = maxZoom;
        this.storable = storable;
        this.credit = credit;
    }
}

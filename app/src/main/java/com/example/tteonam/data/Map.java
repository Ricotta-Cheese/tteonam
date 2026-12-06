package com.example.tteonam.data;

import java.util.List;

public class Map {
    /**
     * @param lat1 위도 1
     * @param lng1 경도 1
     * @param lat2 위도 2
     * @param lng2 경도 2
     * @return (지구 상에서) 두 지점 사이의 거리(km)
     */
    public static double getDistance(double lat1, double lng1, double lat2, double lng2){
        double r = 6371.0;
        double phi1 = Math.toRadians(lat1);
        double phi2 = Math.toRadians(lat2);
        double dphi = Math.toRadians(lat2 - lat1);
        double dlambda = Math.toRadians(lng2 - lng1);

        double a = Math.pow(Math.sin(dphi/2),2) + Math.cos(phi1) * Math.cos(phi2) * Math.pow(Math.sin(dlambda/2),2);
        return 2 * r * Math.atan2(Math.sqrt(a), Math.sqrt(1-a));
    }

    /**
     * @param latList 위도 리스트
     * @param lngList 경도 리스트
     * @return (지구 상에서) 지점들 사이 간 거리의 합(km)
     */
    public static double getTotalDistance(double[] latList, double[] lngList){
        double sum = 0;
        for(int i=0; i<latList.length-1; i++){
            sum += getDistance(latList[i], lngList[i], latList[i+1], lngList[i+1]);
        }
        return sum;
    }
}

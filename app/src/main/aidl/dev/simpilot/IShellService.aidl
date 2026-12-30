package dev.simpilot;

interface IShellService {
    String setDefault(String role, int subId) = 1;
    String describeBackend() = 2;
    String mobileUsage(int subId, long startTime, long endTime) = 3;
    String getAllowedNetworkTypes(int subId, int reason) = 4;
    String setAllowedNetworkTypes(int subId, int reason, long allowedNetworkTypes) = 5;
    String servingCells(in int[] subIds) = 6;
    void destroy() = 16777114;
}

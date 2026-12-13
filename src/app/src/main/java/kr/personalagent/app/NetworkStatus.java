package kr.personalagent.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

public final class NetworkStatus {
    private NetworkStatus() {}

    public static String label(Context context) {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        if (manager == null) return "네트워크 확인 불가";
        Network network = manager.getActiveNetwork();
        if (network == null) return "오프라인";
        NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
        if (capabilities == null) return "네트워크 확인 불가";
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return "인터넷 없음";
        }
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "Wi-Fi 연결";
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "모바일 데이터 연결";
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "유선 연결";
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return "VPN 연결";
        return "인터넷 연결";
    }

    public static boolean isOnline(Context context) {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        if (manager == null) return false;
        Network network = manager.getActiveNetwork();
        if (network == null) return false;
        NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
        return capabilities != null &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }
}

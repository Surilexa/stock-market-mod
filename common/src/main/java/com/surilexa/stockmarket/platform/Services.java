package com.surilexa.stockmarket.platform;

import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.platform.services.INetworkHelper;
import com.surilexa.stockmarket.platform.services.IPlatformHelper;
import com.surilexa.stockmarket.platform.services.IRegistryHelper;

import java.util.ServiceLoader;

/** Loads the loader-specific implementation of each platform service via META-INF/services. */
public final class Services {
    public static final IPlatformHelper PLATFORM = load(IPlatformHelper.class);
    public static final INetworkHelper NETWORK = load(INetworkHelper.class);
    public static final IRegistryHelper REGISTRY = load(IRegistryHelper.class);

    private Services() {}

    public static <T> T load(Class<T> clazz) {
        T service = ServiceLoader.load(clazz, Services.class.getClassLoader())
                .findFirst()
                .orElseThrow(() -> new NullPointerException("Failed to load service for " + clazz.getName()));
        StockMarket.LOG.debug("Loaded {} for service {}", service, clazz);
        return service;
    }
}

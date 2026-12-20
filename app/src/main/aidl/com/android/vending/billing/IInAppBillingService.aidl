package com.android.vending.billing;

import android.os.Bundle;

/**
 * رابط استاندارد پرداخت درون‌برنامه‌ای (نسخه ۳). ترتیب متدها نباید تغییر کند،
 * چون شماره هر فراخوانی از روی ترتیب تعیین می‌شود.
 */
interface IInAppBillingService {
    int isBillingSupported(int apiVersion, String packageName, String type);
    Bundle getSkuDetails(int apiVersion, String packageName, String type, in Bundle skusBundle);
    Bundle getBuyIntent(int apiVersion, String packageName, String sku, String type, String developerPayload);
    Bundle getPurchases(int apiVersion, String packageName, String type, String continuationToken);
    int consumePurchase(int apiVersion, String packageName, String purchaseToken);
}

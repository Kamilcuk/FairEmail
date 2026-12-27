package eu.faircode.email;

/*
    This file is part of FairEmail.

    FairEmail is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    FairEmail is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with FairEmail.  If not, see <http://www.gnu.org/licenses/>.

    Copyright 2018-2026 by Marcel Bokhorst (M66B)
*/

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.unifiedpush.android.connector.ConstantsKt;
import org.unifiedpush.android.connector.FailedReason;
import org.unifiedpush.android.connector.PushService;
import org.unifiedpush.android.connector.UnifiedPush;
import org.unifiedpush.android.connector.data.PublicKeySet;
import org.unifiedpush.android.connector.data.PushEndpoint;
import org.unifiedpush.android.connector.data.PushMessage;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ServiceUnifiedPush extends PushService {
    // https://unifiedpush.org/developers/android/
    // curl -d '{"account":"Gmail"}' <endpoint>
    // curl -d '{"email":["me@example.com","work@example.com"]}' <endpoint>

    @Override
    public void onNewEndpoint(@NonNull PushEndpoint endpoint, @NonNull String instance) {
        EntityLog.log(this, "UnifiedPush new endpoint");

        PublicKeySet keys = endpoint.getPubKeySet();
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        prefs.edit()
                .putString("unifiedpush_endpoint", endpoint.getUrl())
                .putString("unifiedpush_p256dh", keys == null ? null : keys.getPubKey())
                .putString("unifiedpush_auth", keys == null ? null : keys.getAuth())
                .apply();
    }

    @Override
    public void onMessage(@NonNull PushMessage message, @NonNull String instance) {
        final Context context = getApplicationContext();
        Helper.getSerialExecutor().submit(new Runnable() {
            @Override
            public void run() {
                try {
                    EntityLog.log(context, "UnifiedPush message" +
                            " size=" + message.getContent().length +
                            " decrypted=" + message.getDecrypted());

                    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
                    if (!prefs.getBoolean("unifiedpush", false))
                        return;

                    JSONObject jmessage = new JSONObject(new String(message.getContent(), StandardCharsets.UTF_8));
                    List<EntityAccount> accounts = getAccounts(context, jmessage);
                    if (accounts.size() > 0)
                        ServiceExternal.poll(context, accounts, "UnifiedPush accounts=" + accounts.size());
                } catch (Throwable ex) {
                    Log.w(ex);
                    EntityLog.log(context, "UnifiedPush " + Log.formatThrowable(ex));
                }
            }
        });
    }

    @Override
    public void onRegistrationFailed(@NonNull FailedReason reason, @NonNull String instance) {
        Log.w("UnifiedPush registration failed reason=" + reason);
        EntityLog.log(this, "UnifiedPush registration failed reason=" + reason);
    }

    @Override
    public void onUnregistered(@NonNull String instance) {
        EntityLog.log(this, "UnifiedPush unregistered");
        clear(this);
    }

    private static List<EntityAccount> getAccounts(Context context, JSONObject jmessage) throws JSONException {
        DB db = DB.getInstance(context);
        if (jmessage.isNull("account") && jmessage.isNull("email"))
            return db.account().getSynchronizingAccounts(null);

        Map<Long, EntityAccount> accounts = new LinkedHashMap<>();

        for (String name : getStrings(jmessage, "account")) {
            EntityAccount account = db.account().getAccount(name);
            if (account == null)
                Log.w("UnifiedPush account not found name=" + name);
            else
                accounts.put(account.id, account);
        }

        for (String email : getStrings(jmessage, "email")) {
            List<EntityAccount> found = db.account().getAccountsByEmail(email);
            if (found.size() == 0)
                Log.w("UnifiedPush account not found email=" + email);
            for (EntityAccount account : found)
                accounts.put(account.id, account);
        }

        return new ArrayList<>(accounts.values());
    }

    private static List<String> getStrings(JSONObject jobject, String key) throws JSONException {
        List<String> result = new ArrayList<>();
        if (jobject.isNull(key))
            return result;

        JSONArray jarray = jobject.optJSONArray(key);
        if (jarray == null)
            result.add(jobject.getString(key));
        else
            for (int i = 0; i < jarray.length(); i++)
                result.add(jarray.getString(i));
        return result;
    }

    static void init(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        if (prefs.getBoolean("unifiedpush", false))
            register(context);
    }

    static void register(Context context) {
        Helper.getSerialExecutor().submit(new Runnable() {
            @Override
            public void run() {
                try {
                    String distributor = UnifiedPush.getSavedDistributor(context);
                    EntityLog.log(context, "UnifiedPush register distributor=" + distributor);
                    if (distributor == null) // Uninstalled
                        clear(context);
                    else
                        UnifiedPush.register(context, ConstantsKt.INSTANCE_DEFAULT,
                                context.getString(R.string.app_name), null);
                } catch (Throwable ex) {
                    Log.e(ex);
                }
            }
        });
    }

    static void unregister(Context context) {
        clear(context);
        Helper.getSerialExecutor().submit(new Runnable() {
            @Override
            public void run() {
                try {
                    EntityLog.log(context, "UnifiedPush unregister");
                    UnifiedPush.unregister(context, ConstantsKt.INSTANCE_DEFAULT);
                } catch (Throwable ex) {
                    Log.e(ex);
                }
            }
        });
    }

    private static void clear(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit()
                .remove("unifiedpush")
                .remove("unifiedpush_endpoint")
                .remove("unifiedpush_p256dh")
                .remove("unifiedpush_auth")
                .apply();
    }
}

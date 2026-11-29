package org.classecho.app;

import android.accounts.Account;
import android.app.PendingIntent;
import android.content.Context;
import com.google.android.gms.auth.api.identity.*;
import com.google.android.gms.common.api.Scope;
import com.google.android.gms.tasks.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.json.*;

/** Google Play services owns refresh credentials. The app holds short-lived tokens in memory only. */
final class DirectGoogle implements PhoneMail.Google {
    static final List<String> SCOPE_NAMES=Arrays.asList("openid","https://www.googleapis.com/auth/userinfo.email","https://www.googleapis.com/auth/classroom.courses.readonly","https://www.googleapis.com/auth/classroom.rosters.readonly","https://www.googleapis.com/auth/classroom.profile.emails","https://www.googleapis.com/auth/drive.file","https://www.googleapis.com/auth/gmail.send");
    static List<Scope> scopes(){List<Scope> out=new ArrayList<>();for(String s:SCOPE_NAMES)out.add(new Scope(s));return out;}
    static final class AuthorizationNeeded extends IOException {
        final PendingIntent resolution;
        AuthorizationNeeded(PendingIntent intent){super("Connect your Google account again to continue.");resolution=intent;}
    }
    final Context context;final String account;private String token="";private long expires;
    private volatile HttpURLConnection active;
    DirectGoogle(Context context,String account){this.context=context.getApplicationContext();this.account=account;}
    static Task<AuthorizationResult> authorize(Context context,String account,boolean choose){
        AuthorizationRequest.Builder request=AuthorizationRequest.builder().setRequestedScopes(scopes());
        if(choose)request.setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT);
        else if(!account.isEmpty())request.setAccount(new Account(account,"com.google"));
        return Identity.getAuthorizationClient(context).authorize(request.build());
    }
    public void ensureAccess()throws Exception{access();}
    void cancel(){HttpURLConnection connection=active;if(connection!=null)connection.disconnect();}
    private String access() throws Exception {
        if(!token.isEmpty()&&System.currentTimeMillis()<expires)return token;
        AuthorizationResult result=Tasks.await(authorize(context,account,false),45,TimeUnit.SECONDS);
        if(result.hasResolution())throw new AuthorizationNeeded(result.getPendingIntent());
        token=result.getAccessToken();if(token==null||token.isEmpty())throw new IOException("Google did not grant access. Connect again.");
        expires=System.currentTimeMillis()+45*60*1000L;return token;
    }
    JSONObject call(String method,String url,JSONObject body) throws Exception{return request(method,url,body,null).json;}
    static final class Response {JSONObject json;String location;}
    Response request(String method,String address,JSONObject body,File file) throws Exception {
        URL url=new URL(address);String host=url.getHost();
        if(!url.getProtocol().equals("https")||!Arrays.asList("classroom.googleapis.com","www.googleapis.com","gmail.googleapis.com","openidconnect.googleapis.com").contains(host))throw new IOException("Invalid Google service address");
        String credential=access();return raw(method,url,body,file,credential);
    }
    private Response raw(String method,URL url,JSONObject body,File file,String credential) throws Exception {
        HttpURLConnection connection=(HttpURLConnection)url.openConnection();active=connection;
        connection.setConnectTimeout(10000);connection.setReadTimeout(file==null?45000:300000);connection.setInstanceFollowRedirects(false);connection.setRequestMethod(method);connection.setRequestProperty("Authorization","Bearer "+credential);
        try {
            if(file!=null||body!=null){connection.setDoOutput(true);connection.setRequestProperty("Content-Type",file==null?"application/json; charset=UTF-8":"audio/wav");
                if(file!=null){connection.setFixedLengthStreamingMode(file.length());try(InputStream in=new FileInputStream(file);OutputStream out=connection.getOutputStream()){ClassroomClient.copy(in,out);}}
                else {byte[] bytes=body.toString().getBytes(StandardCharsets.UTF_8);connection.setFixedLengthStreamingMode(bytes.length);try(OutputStream out=connection.getOutputStream()){out.write(bytes);}}
            }
            int code=connection.getResponseCode();
            if(code==401){expires=0;Identity.getAuthorizationClient(context).clearToken(ClearTokenRequest.builder().setToken(credential).build());throw new IOException("Google access expired. Connect again before retrying.");}
            if(code<200||code>=300)throw new IOException(code==403?"Google denied access. Check the teaching account, granted permissions, and school policy.":"Google request failed ("+code+").");
            Response response=new Response();response.location=connection.getHeaderField("Location");ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(InputStream in=connection.getInputStream()){byte[] block=new byte[8192];int n;while((n=in.read(block))!=-1){if(bytes.size()+n>8_000_000)throw new IOException("Google response is too large");bytes.write(block,0,n);}}
            response.json=bytes.size()==0?new JSONObject():new JSONObject(bytes.toString("UTF-8"));return response;
        }catch(SocketTimeoutException error){throw new IOException("Google timed out. Check the phone’s internet connection and retry.",error);}
        finally{if(active==connection)active=null;connection.disconnect();}
    }
    JSONObject identify(AuthorizationResult result) throws Exception {
        if(result.hasResolution())throw new AuthorizationNeeded(result.getPendingIntent());
        if(!result.getGrantedScopes().containsAll(SCOPE_NAMES.subList(1,SCOPE_NAMES.size())))throw new IOException("Allow the requested Classroom, recording-sharing, and email permissions to connect.");
        token=result.getAccessToken();expires=System.currentTimeMillis()+45*60*1000L;
        if(token==null||token.isEmpty())throw new IOException("Google did not return an access token");
        return call("GET","https://openidconnect.googleapis.com/v1/userinfo",null);
    }
    JSONArray pages(String path,String field) throws Exception {
        JSONArray all=new JSONArray();String page="";
        do{JSONObject result=call("GET","https://classroom.googleapis.com/v1/"+path+(path.contains("?")?"&":"?")+"pageSize=100"+(page.isEmpty()?"":"&pageToken="+URLEncoder.encode(page,"UTF-8")),null);
            JSONArray values=result.optJSONArray(field);if(values!=null)for(int i=0;i<values.length();i++)all.put(values.getJSONObject(i));page=result.optString("nextPageToken");
        }while(!page.isEmpty());return all;
    }
    JSONArray classes() throws Exception{return pages("courses?teacherId=me&courseStates=ACTIVE&courseStates=ARCHIVED","courses");}
    public JSONObject roster(String id) throws Exception {
        JSONObject course=null;JSONArray classes=classes();for(int i=0;i<classes.length();i++)if(classes.getJSONObject(i).getString("id").equals(id))course=classes.getJSONObject(i);
        if(course==null)throw new IOException("This Google account does not teach that class");
        JSONArray all=pages("courses/"+URLEncoder.encode(id,"UTF-8")+"/students","students");SortedMap<String,JSONObject> students=new TreeMap<>();int missing=0;
        for(int i=0;i<all.length();i++){JSONObject profile=all.getJSONObject(i).optJSONObject("profile");if(profile==null){missing++;continue;}
            String email=profile.optString("emailAddress").trim().toLowerCase(Locale.ROOT);
            if(!email.matches("[^\\s@,;<>\\r\\n]+@[^\\s@,;<>\\r\\n]+\\.[^\\s@,;<>\\r\\n]+")){missing++;continue;}
            JSONObject name=profile.optJSONObject("name");students.put(email,Db.obj("email",email,"name",name==null?email:name.optString("fullName",email)));
        }
        JSONArray result=new JSONArray();for(JSONObject student:students.values())result.put(student);
        return Db.obj("id",id,"name",course.getString("name"),"students",result,"missing_emails",missing);
    }
    public String upload(JSONObject payload,File audio) throws Exception {
        Response start=request("POST","https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id",Db.obj("name",payload.getString("title")+".wav","mimeType","audio/wav"),null);
        if(start.location==null||!start.location.startsWith("https://www.googleapis.com/"))throw new IOException("Google did not return an upload session");
        return request("PUT",start.location,null,audio).json.getString("id");
    }
    public void grant(String file,String email) throws Exception {call("POST","https://www.googleapis.com/drive/v3/files/"+file+"/permissions?sendNotificationEmail=false",Db.obj("type","user","role","reader","emailAddress",email));}
    public String send(String recipient,String subject,String body) throws Exception {
        if(subject.contains("\r")||subject.contains("\n")||!recipient.matches("[^\\s@,;<>]+@[^\\s@,;<>]+\\.[^\\s@,;<>]+"))throw new IOException("Invalid email header");
        String encodedSubject="=?UTF-8?B?"+android.util.Base64.encodeToString(subject.getBytes(StandardCharsets.UTF_8),android.util.Base64.NO_WRAP)+"?=";
        String mime="From: "+account+"\r\nTo: "+recipient+"\r\nSubject: "+encodedSubject+"\r\nMIME-Version: 1.0\r\nContent-Type: text/plain; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n"+android.util.Base64.encodeToString(body.getBytes(StandardCharsets.UTF_8),android.util.Base64.CRLF);
        String raw=android.util.Base64.encodeToString(mime.getBytes(StandardCharsets.UTF_8),android.util.Base64.URL_SAFE|android.util.Base64.NO_WRAP|android.util.Base64.NO_PADDING);
        return call("POST","https://gmail.googleapis.com/gmail/v1/users/me/messages/send",Db.obj("raw",raw)).getString("id");
    }
}

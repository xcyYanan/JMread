package com.local.litereader.perf;

import java.net.URI;
import java.net.URISyntaxException;
import java.text.Normalizer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ClipPasteModel {
    private static final long MAX_AGE_MS=180_000L, FUTURE_GRACE_MS=5_000L;
    private static final int MAX_TEXT_LENGTH=4096;
    private static final Pattern URL=Pattern.compile("(?i)(?<![a-z0-9_/@])https?://[^\\p{Z}\\s<>\"“”‘’《》【】\\[\\]]+");
    private static final Pattern SCHEME=Pattern.compile("(?i)[a-z][a-z0-9+.-]*://");
    private static final Pattern ALBUM_PATH=Pattern.compile("(?i)/(?:album|photo)/([0-9]{3,12})(?:/([^/\\\\?#\\p{Cntrl}]+))?/?");
    private static final Pattern MENTION=Pattern.compile("@[\\p{L}\\p{M}\\p{N}_][\\p{L}\\p{M}\\p{N}_.-]*");
    // Find complete runs, never a matching slice of a longer number; letters aren't separators we require.
    private static final Pattern NUMBER_RUN=Pattern.compile("[0-9]+");
    private static final Pattern UNRELATED=Pattern.compile("(?i)(?:验证码|密码|手机号|手机号码|电话号码|订单|物流|快递单|(?<![\\p{L}_])(?:otp|order|password|phone|tracking)(?![\\p{L}_]))");
    private static final String TRAILING=" )]}.,;!。！？、…";
    private static final String NUMBER_LINKS=".:-/–—";

    private ClipPasteModel() { }

    static boolean isRecent(long timestamp,long now){
        return timestamp>0 && timestamp>=now-MAX_AGE_MS && timestamp<=now+FUTURE_GRACE_MS;
    }

    static String parse(CharSequence text){
        if(text==null || text.length()>MAX_TEXT_LENGTH) return null;
        String normalized=decimalDigits(Normalizer.normalize(text,Normalizer.Form.NFKC));
        if(normalized.length()>MAX_TEXT_LENGTH) return null;

        // Reject data extracted from non-share URLs and their query parameters.
        if(SCHEME.matcher(normalized).find()) return shareLink(normalized);
        String body=MENTION.matcher(normalized).replaceAll(" ");
        if(UNRELATED.matcher(body).find()) return null;

        String selected=null;
        Matcher run=NUMBER_RUN.matcher(body);
        while(run.find()){
            if(run.end()-run.start()<3 || run.end()-run.start()>12) continue;
            if(linkedToAnotherRun(body,run.start()-1,-1) || linkedToAnotherRun(body,run.end(),1)) continue;
            String digits=valid(run.group());
            if(digits==null) continue;
            if(selected!=null && !selected.equals(digits)) return null;
            selected=digits;
        }
        return selected;
    }

    private static String decimalDigits(String normalized){
        StringBuilder text=new StringBuilder(normalized.length());
        normalized.codePoints().forEach(cp->{
            int value=Character.digit(cp,10);
            if(value>=0 && Character.getType(cp)==Character.DECIMAL_DIGIT_NUMBER) text.append((char)('0'+value));
            else text.appendCodePoint(cp);
        });
        return text.toString();
    }

    private static boolean linkedToAnotherRun(String text,int neighbor,int step){
        // Don't take one side of a date, time or decimal, even around ordinary horizontal spaces.
        int i=skipSpace(text,neighbor,step);
        if(i<0 || i>=text.length() || NUMBER_LINKS.indexOf(text.charAt(i))<0) return false;
        i=skipSpace(text,i+step,step);
        return i>=0 && i<text.length() && text.charAt(i)>='0' && text.charAt(i)<='9';
    }

    private static int skipSpace(String text,int i,int step){
        while(i>=0 && i<text.length()){
            char c=text.charAt(i);
            if(c=='\n' || c=='\r' || !(Character.isWhitespace(c)||Character.isSpaceChar(c))) break;
            i+=step;
        }
        return i;
    }

    private static String shareLink(String normalized){
        Matcher url=URL.matcher(normalized);
        if(!url.find()) return null;
        String candidate=url.group();
        if(url.find()) return null;
        int end=candidate.length();
        while(end>0 && TRAILING.indexOf(candidate.charAt(end-1))>=0){
            if(candidate.charAt(end-1)=='.' && end>1 && candidate.charAt(end-2)=='/') return null;
            end--;
        }
        try{
            URI uri=new URI(candidate.substring(0,end));
            if(uri.getHost()==null || uri.getUserInfo()!=null || uri.getPath()==null) return null;
            Matcher path=ALBUM_PATH.matcher(uri.getPath());
            if(!path.matches() || ".".equals(path.group(2)) || "..".equals(path.group(2))) return null;
            return valid(path.group(1));
        }catch(URISyntaxException invalid){return null;}
    }

    private static String valid(String digits){
        for(int i=0;i<digits.length();i++)if(digits.charAt(i)!='0')return digits;
        return null;
    }
}

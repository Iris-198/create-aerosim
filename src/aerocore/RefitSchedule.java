// SPDX-License-Identifier: MPL-2.0

package aerocore;

import java.util.ArrayDeque;

/** 合并短时间结构修改并限制实际拟合频率，持续建造时也不会无限延期。 */
public final class RefitSchedule {
    private final ArrayDeque<Long> attempts=new ArrayDeque<>();
    private long first=Long.MIN_VALUE,last;
    public void request(long tick){if(first==Long.MIN_VALUE)first=tick;last=tick;}
    public boolean pending(){return first!=Long.MIN_VALUE;}
    private void expire(long tick){while(!attempts.isEmpty()&&tick-attempts.getFirst()>=20)attempts.removeFirst();}
    public long due(long tick,int debounce,int perSecond){
        expire(tick);if(!pending())return Long.MAX_VALUE;
        long due=Math.min(last+Math.max(0,debounce),first+20);
        if(attempts.size()>=Math.max(1,perSecond))due=Math.max(due,attempts.getFirst()+20);
        return due;
    }
    public boolean claim(long tick,int debounce,int perSecond){
        if(tick<due(tick,debounce,perSecond))return false;
        attempts.addLast(tick);first=Long.MIN_VALUE;return true;
    }
    public void cancel(){first=Long.MIN_VALUE;}
    public void clear(){cancel();attempts.clear();}
}

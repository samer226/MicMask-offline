// Host unit test: clang++ -std=c++17 -O2 -I.. reader_test.cpp -o reader_test && ./reader_test (zig c++ needs -mcpu=baseline)
// Simulate the writer / reader on the host: verify alignment, forward jump, comfort noise on underrun, pass-through, resampling
#include "../reader.h"
#include <cstdio>
#include <cstdlib>
#include <memory>
#include <vector>
#include <cmath>
using namespace mm;
static MmPcm* P; static MmSlot S{};
static void writeN(int n, int16_t v){ uint64_t w=P->writeFrame.load(); for(int i=0;i<n;i++) P->samples[(w+i)%MM_CAPACITY].store(v); P->writeFrame.store(w+n); P->heartbeatNs.store(mmNowNs()); }
int main(){ setvbuf(stdout,nullptr,_IONBF,0);
  auto mem = std::unique_ptr<MmPcm>(static_cast<MmPcm*>(calloc(1,sizeof(MmPcm)))); P=mem.get();
  Reader r; std::vector<int16_t> out(4800);
  int fails=0; auto chk=[&](bool c,const char* m){ printf("%s %s\n", c?"PASS":"FAIL", m); if(!c) fails++; };
  // uninitialized -> pass through
  chk(!r.fill(P,&S,out.data(),false,1,48000,480),"未初始化放行");
  P->version=1;P->rate=48000;P->capacity=MM_CAPACITY;P->magic.store(MM_PCM_MAGIC);P->targetMs.store(40);P->generation.store(1);
  writeN(4800,1000); P->state.store(0);
  chk(!r.fill(P,&S,out.data(),false,1,48000,480),"state=0 放行");
  P->state.store(1); writeN(480,1000);
  bool ok=r.fill(P,&S,out.data(),false,1,48000,480);
  // round 6: when switching from the real mic to shared audio, the first 8 ms (384 frames) are crossfaded with the existing buffer content, and the rest is unchanged
  chk(ok && out[400]==1000 && out[479]==1000,"正常读取 48k 单声道（前 8 ms 交叉淡化）");
  // underrun after the buffer is drained: target 40ms = 1920 frames of cushion, 5 reads of 480 in a row -> the 5th underruns
  for(int i=0;i<4;i++) r.fill(P,&S,out.data(),false,1,48000,480);
  ok=r.fill(P,&S,out.data(),false,1,48000,480);
  int maxabs=0; for(int i=0;i<480;i++) maxabs=std::max(maxabs,abs(out[i]));
  chk(ok && maxabs<=3 && S.underrun.load()>0,"欠载补 ±3 LSB 舒适噪声");
  // backlog: write 500 ms then read -> forward jump to the target latency
  writeN(24000,2000); uint64_t sk=S.skipped.load();
  r.fill(P,&S,out.data(),false,1,48000,480);
  chk(S.skipped.load()>sk && out[479]==2000,"落后超过 目标+60ms 前跳（8 ms 拼接后到新位置）");
  // stereo float 16k downsampling
  writeN(4800,-8000); std::vector<float> f(640*2);
  ok=r.fill(P,&S,f.data(),true,2,16000,640);
  chk(ok && f[0]<-0.2f && f[1]==f[0],"16k 立体声 float 下采样");
  // heartbeat expired -> pass through
  P->heartbeatNs.store(mmNowNs()-600000000ULL);
  // round 6: after the heartbeat expires the first read fades back to the real mic first (returns true), and only then passes through
  bool fadeBack=r.fill(P,&S,out.data(),false,1,48000,480);
  chk(fadeBack && !r.fill(P,&S,out.data(),false,1,48000,480),"心跳 >500ms 放行真麦（先淡回一次）");
  // generation changed -> realign
  writeN(4800,3000); P->generation.store(2);
  ok=r.fill(P,&S,out.data(),false,1,48000,480); chk(ok&&out[479]==3000,"generation 变化重新对齐");
  // ---------------- round 6: smooth splicing ----------------
  auto maxStep=[](const std::vector<int16_t>& v,int a,int b){int m=0;for(int i=a+1;i<b;i++)m=std::max(m,abs(v[i]-v[i-1]));return m;};
  auto writeSine=[&](int n,int amp,double hz,uint64_t& ph){uint64_t w=P->writeFrame.load();for(int i=0;i<n;i++){P->samples[(w+i)%MM_CAPACITY].store(int16_t(amp*std::sin(2*M_PI*hz*double(ph++)/48000.0)));}P->writeFrame.store(w+n);P->heartbeatNs.store(mmNowNs());};
  {
    // real mic -> shared: the buffer holds a constant 8000 as the "real mic", and the shared audio is a sine near 0; the first segment must not jump hard (crossfade 8 ms = 384 frames)
    Reader r2; MmSlot S2{}; uint64_t ph=0; P->generation.store(7); P->state.store(1);
    writeSine(9600,6000,220,ph);
    std::vector<int16_t> o(480,8000);
    bool ok2=r2.fill(P,&S2,o.data(),false,1,48000,480);
    int st=std::max(abs(o[0]-8000),maxStep(o,0,480));
    chk(ok2 && st<400,"第6轮 真麦→共享 交叉淡化无硬跳");
    printf("  real mic->shared max jump %d (about 8000 if switched directly without the crossfade)\n",st);
    // after several consecutive reads (the writer writes in sync), shared -> real mic (state=0): this read should be rewritten to fade back to the real mic
    for(int k=0;k<5;k++){writeSine(480,6000,220,ph);std::vector<int16_t> t(480);r2.fill(P,&S2,t.data(),false,1,48000,480);}
    std::vector<int16_t> prev(480); writeSine(480,6000,220,ph); r2.fill(P,&S2,prev.data(),false,1,48000,480);
    P->state.store(0);
    std::vector<int16_t> o2(480,-7000);
    bool mod=r2.fill(P,&S2,o2.data(),false,1,48000,480);
    int st2=std::max(abs(o2[0]-prev[479]),maxStep(o2,0,480));
    chk(mod && o2[479]>-7100 && o2[479]<-6800 && st2<600,"第6轮 共享→真麦 淡回真麦（本次改写，之后放行）");
    printf("  shared->real mic seam jump %d, last sample %d\n",st2,o2[479]);
    std::vector<int16_t> o3(480,-7000);
    chk(!r2.fill(P,&S2,o3.data(),false,1,48000,480) && o3[0]==-7000,"第6轮 之后照常放行真麦");
    P->state.store(1);
    // forward jump: a 400 ms sine backlog, the reader is behind -> forward jump, no hard jump at the splice (220 Hz sine, amplitude 6000, max change per sample about 173)
    Reader r3; MmSlot S3{}; P->generation.store(8);
    writeSine(4800,6000,220,ph);
    std::vector<int16_t> a(480); r3.fill(P,&S3,a.data(),false,1,48000,480);
    writeSine(19200,6000,220,ph);     // 400 ms backlog > target 40 + 60
    std::vector<int16_t> b(960); r3.fill(P,&S3,b.data(),false,1,48000,960);
    std::vector<int16_t> ab(a); ab.insert(ab.end(),b.begin(),b.end());
    int js=maxStep(ab,0,int(ab.size()));
    chk(S3.skipped.load()>0 && S3.smoothed.load()>=1 && js<400,"第6轮 前跳 WSOLA 拼接无硬跳变");
    printf("  forward jump %llu frames, smoothed %llu times, max jump %d (the sine itself is about 173)\n",(unsigned long long)S3.skipped.load(),(unsigned long long)S3.smoothed.load(),js);
    // underrun: after reading empty, the last sample fades out over 5 ms; on recovery it fades in over 5 ms
    Reader r4; MmSlot S4{}; P->generation.store(9);
    { uint64_t w=P->writeFrame.load(); for(int i=0;i<1920;i++) P->samples[(w+i)%MM_CAPACITY].store(9000); P->writeFrame.store(w+1920); P->heartbeatNs.store(mmNowNs()); }
    std::vector<int16_t> u(2400); r4.fill(P,&S4,u.data(),false,1,48000,2400);   // 1920 have data + 480 underrun
    int us=maxStep(u,1900,2400);
    chk(S4.underrun.load()>0 && us<500 && abs(u[2399])<=3,"第6轮 欠载 5 ms 淡出到舒适噪声");
    { uint64_t w=P->writeFrame.load(); for(int i=0;i<4800;i++) P->samples[(w+i)%MM_CAPACITY].store(9000); P->writeFrame.store(w+4800); P->heartbeatNs.store(mmNowNs()); }
    std::vector<int16_t> u2(480); r4.fill(P,&S4,u2.data(),false,1,48000,480);
    int us2=maxStep(u2,0,480);
    chk(abs(u2[0])<500 && u2[479]==9000 && us2<500,"第6轮 欠载恢复 5 ms 淡入");
    printf("  underrun fade-out max jump %d, recovery fade-in max jump %d\n",us,us2);
  }
  printf("passthru=%llu underrunFrames=%llu skipped=%llu\n",(unsigned long long)S.passthru.load(),(unsigned long long)S.underrun.load(),(unsigned long long)S.skipped.load());
  return fails;
}

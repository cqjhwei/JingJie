import {mkdirSync,writeFileSync} from 'node:fs';
import {execFileSync} from 'node:child_process';
// Existing nine-part mark. A quarter turn repeats each arm and its inset.
const square='M-99 -127 H99 C114.464 -127 127 -114.464 127 -99 V99 C127 114.464 114.464 127 99 127 H-99 C-114.464 127 -127 114.464 -127 99 V-99 C-127 -114.464 -114.464 -127 -99 -127 Z';
const triangle='M-103.5 -412 H103.5 C106.534 -412 109.268 -410.173 110.429 -407.37 C111.59 -404.567 110.948 -401.341 108.803 -399.197 L14.142 -304.536 C6.332 -296.726 -6.332 -296.726 -14.142 -304.536 L-108.803 -399.197 C-110.948 -401.341 -111.59 -404.567 -110.429 -407.37 C-109.268 -410.173 -106.534 -412 -103.5 -412 Z';
const arm='M-221.849 -399.849 C-213.648 -408.05 -200.352 -408.05 -192.151 -399.849 L-32.527 -240.225 C-14.563 -222.261 14.563 -222.261 32.527 -240.225 L192.151 -399.849 C200.352 -408.05 213.648 -408.05 221.849 -399.849 L271.849 -349.849 C280.05 -341.648 280.05 -328.352 271.849 -320.151 L151.707 -200.009 C144.018 -192.32 133.59 -188 122.716 -188 H-122.716 C-133.59 -188 -144.018 -192.32 -151.707 -200.009 L-271.849 -320.151 C-280.05 -328.352 -280.05 -341.648 -271.849 -349.849 Z';
const blue='#0167FA', angles=[0,90,180,270];
const rounded='M279 0H975 C1129.09 0 1254 124.91 1254 279 V975 C1254 1129.09 1129.09 1254 975 1254 H279 C124.91 1254 0 1129.09 0 975 V279 C0 124.91 124.91 0 279 0Z';
const header='<?xml version="1.0" encoding="utf-8"?>\n', android='xmlns:android="http://schemas.android.com/apk/res/android"';
const write=(file,s)=>writeFileSync(file,header+s+'\n');
mkdirSync('art',{recursive:true});
for(const radius of [0,279]) {
  write('art/JingJie'+(radius?'-round':'')+'.svg',
  '<svg xmlns="http://www.w3.org/2000/svg" width="1254" height="1254" viewBox="0 0 1254 1254">\n'+
  '  <rect width="1254" height="1254" rx="'+radius+'" fill="'+blue+'"/>\n  <g fill="#FFFFFF" transform="translate(627 627)">\n'+
  '    <path d="'+square+'"/>\n'+angles.map(deg=>
  '    <g transform="rotate('+deg+')">\n      <path d="'+triangle+'"/>\n      <path d="'+arm+'"/>\n    </g>\n').join('')+
  '  </g>\n</svg>');
}
const vector=(size,paths)=>'<vector '+android+' android:width="'+size+'dp" android:height="'+size+'dp" android:viewportWidth="1254" android:viewportHeight="1254">\n'+paths+'</vector>';
const path=(d,fill='#FFFFFF')=>'    <path android:fillColor="'+fill+'" android:pathData="'+d+'"/>\n';
const mark=scale=>'  <group android:translateX="627" android:translateY="627" android:scaleX="'+scale+'" android:scaleY="'+scale+'">\n'+
  path(square)+angles.map(deg=>'    <group android:rotation="'+deg+'">\n  '+path(triangle)+'  '+path(arm)+'    </group>\n').join('')+'  </group>\n';
write('res/drawable/ic_launcher_foreground.xml',vector(108,mark(0.7023)));
write('res/drawable/ic_launcher_background.xml',vector(108,path('M0 0H1254V1254H0Z',blue)));
write('res/drawable/logo_header.xml',vector(44,path(rounded,blue)+mark(1)));
mkdirSync('res/mipmap-anydpi-v33',{recursive:true});
for(const name of ['ic_launcher','ic_launcher_round'])write('res/mipmap-anydpi-v33/'+name+'.xml',
  '<adaptive-icon '+android+'>\n    <background android:drawable="@drawable/ic_launcher_background" />\n'+
  '    <foreground android:drawable="@drawable/ic_launcher_foreground" />\n'+
  '    <monochrome android:drawable="@drawable/ic_launcher_foreground" />\n</adaptive-icon>');
for(const [density,size] of Object.entries({mdpi:48,hdpi:72,xhdpi:96,xxhdpi:144,xxxhdpi:192}))
  execFileSync('inkscape',['art/JingJie-round.svg','--export-width='+size,'--export-filename=res/mipmap-'+density+'/ic_launcher.png']);

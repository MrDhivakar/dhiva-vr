// Builds www/ from the website files and generates the android/ project.
import {execSync} from 'node:child_process';
import fs from 'node:fs';
const run = c => execSync(c, {stdio: 'inherit'});
function patch(text, find, repl, what) {
  if (!text.includes(find)) throw new Error('Could not patch: ' + what);
  return text.replace(find, () => repl);
}

fs.rmSync('www', {recursive: true, force: true});
fs.mkdirSync('www');
let html = fs.readFileSync('index.html', 'utf8');
html = patch(html, '</head>', '<script src="native.js"></script>\n</head>', 'native.js');
html = html.replaceAll('Open in Safari', 'Open in browser')
  .replaceAll('Your iPhone as', 'Your phone as')
  .replaceAll('Open this in Safari and allow', 'Allow')
  .replaceAll('Open this link in Safari and allow camera access.', 'Allow camera access in Settings > Apps > SK Vision.');
fs.writeFileSync('www/index.html', html);
fs.copyFileSync('mobile/native.js', 'www/native.js');

fs.rmSync('android', {recursive: true, force: true});
run('npx cap add android');

const mf = 'android/app/src/main/AndroidManifest.xml';
fs.writeFileSync(mf, patch(fs.readFileSync(mf, 'utf8'), '</manifest>',
`    <uses-permission android:name="android.permission.CAMERA" />
    <uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />
    <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
    <uses-feature android:name="android.hardware.camera" android:required="false" />
</manifest>`, 'permissions'));
fs.copyFileSync('mobile/MainActivity.java',
  'android/app/src/main/java/com/sudhakaran/skvision/MainActivity.java');

// Same signing key on every build, so a new APK installs over the old one.
const gr = 'android/app/build.gradle';
fs.writeFileSync(gr, patch(fs.readFileSync(gr, 'utf8'), '    buildTypes {',
`    signingConfigs {
        debug {
            storeFile file('../../mobile/debug.keystore')
            storePassword 'android'
            keyAlias 'androiddebugkey'
            keyPassword 'android'
        }
    }
    buildTypes {`, 'signing'));
console.log('android/ is ready');

import { launch } from './launcher.js';

const mode = process.argv[2];
if (mode !== 'dev' && mode !== 'smoke') {
  console.error('Choose dev or smoke.');
  process.exitCode = 2;
} else {
  try {
    process.exitCode = await launch(mode, process.argv.slice(3));
  } catch {
    // Do not dump validation input, child environment or connection secrets.
    console.error('Olympus launcher failed. Check the local configuration, database and Gradle wrapper.');
    process.exitCode = 1;
  }
}

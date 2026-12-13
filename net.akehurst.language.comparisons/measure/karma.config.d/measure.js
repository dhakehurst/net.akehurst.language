// Karma settings for the JS measurements: no time limits, and serve the exported corpus (MEASURE_JS_CORPUS) read-only
config.set({
  browserNoActivityTimeout: 7200000, browserDisconnectTimeout: 7200000, captureTimeout: 600000,
  client: { captureConsole: true, mocha: { timeout: 0 } }
});
if (process.env.MEASURE_JS_CORPUS) config.files.push({ pattern: process.env.MEASURE_JS_CORPUS + '/**/*', included: false, served: true, watched: false });

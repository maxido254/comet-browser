'use strict';
// Builds the filter engine from the downloaded lists away from the main thread.
const { parentPort, workerData } = require('worker_threads');
const { FiltersEngine } = require('@ghostery/adblocker');
const bytes = FiltersEngine.parse(workerData.text, { enableCompression: true }).serialize();
parentPort.postMessage(bytes, [bytes.buffer]);

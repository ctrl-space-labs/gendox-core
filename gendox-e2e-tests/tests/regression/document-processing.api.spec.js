const fs = require('fs');
const { test, expect } = require('../../support/workspace');
const { call, ok, json, projectPath } = require('../../support/domain');
const documents = require('../../page-objects/apis/documents');
const { getSectionEmbedding } = require('../../page-objects/apis/embeddingsProject');

/**
 * Processing turns an uploaded document into sections (splitter job) and makes those sections
 * searchable (training job, embeddings). These tests describe what a user expects from it, with
 * the mock embedding model, and do not depend on how the jobs choose what to process.
 *
 * "Searchable" means semantic search in the agent returns a section of the document: the
 * user-visible effect of both jobs having run for it.
 */

// Long enough for the upload poller (every 10 s) and both jobs, with the mock models.
const PROCESSED_WITHIN = 90_000;

const setAutomaticProcessing = async (api, w, on) => {
    const project = await json(await call(api, w, 'get', projectPath(w)));
    await ok(await call(api, w, 'put', projectPath(w), { ...project, autoTraining: on }));
};

// A text file of its own, so each document has a name and content no other test shares.
const uploadText = async (api, w, testInfo, name, extraText = '') => {
    const file = testInfo.outputPath(`${name}.txt`);
    fs.writeFileSync(file, `${name}\n\nThe method of least squares fits a line to measured points (${name}). ${extraText}\n`);
    await ok(await documents.uploadDocument(api, w.ownerToken, w.organizationId, w.projectId, file));
    const listing = await json(await call(api, w, 'get', `${projectPath(w)}/documents?size=100`));
    const document = listing.content.find(d => d.title === name);
    expect(document, `${name} is in the agent's documents`).toBeTruthy();
    return document;
};

// "Process now", the button in the agent settings and the knowledge page
const processNow = async (api, w) =>
    ok(await call(api, w, 'get', `${projectPath(w)}/splitting/training?jobName=SPLITTER_AND_TRAINING&projectId=${w.projectId}`));

const sectionCount = async (api, w, documentId) => {
    const document = await json(await call(api, w, 'get', `/documents/${documentId}`));
    return document.documentInstanceSections?.length ?? 0;
};

const searchableIds = async (api, w) => {
    const sections = await json(await call(api, w, 'post', `/messages/search?projectId=${w.projectId}&size=100`, { value: 'least squares' }));
    return new Set(sections.map(section => section.documentInstanceDTO?.id));
};

const expectSearchable = (api, w, document) =>
    expect.poll(async () => (await searchableIds(api, w)).has(document.id), {
        message: `${document.title} is found by semantic search`,
        timeout: PROCESSED_WITHIN,
        intervals: [2000, 3000, 5000],
    }).toBe(true);

const expectSplit = (api, w, document) =>
    expect.poll(() => sectionCount(api, w, document.id), {
        message: `${document.title} has sections`,
        timeout: PROCESSED_WITHIN,
        intervals: [2000, 3000, 5000],
    }).toBeGreaterThan(0);

test.describe('Document processing', { tag: ['@background', '@p1'] }, () => {
    test('rerunning the splitter keeps unchanged sections and training makes them searchable', async ({ api, workspace: w }, testInfo) => {
        await setAutomaticProcessing(api, w, false);
        const docs = [
            await uploadText(api, w, testInfo, 'reprocess'),
            await uploadText(api, w, testInfo, 'second'),
            await uploadText(api, w, testInfo, 'literal-token', '<|endoftext|>'),
        ];
        const [doc] = docs;
        const run = async (jobName, name, previous = 0) => {
            const base = projectPath(w);
            await ok(await call(api, w, 'get', `${base}/splitting/training?jobName=${jobName}&projectId=${w.projectId}`,
                { from: '2000-01-01T00:00:00Z', to: new Date().toISOString() }));
            let latest;
            await expect.poll(async () => {
                const jobs = await json(await call(api, w, 'get', `${base}/jobs?jobName=${name}&sort=jobExecutionId,desc&size=1`));
                latest = jobs.content[0];
                return latest?.jobExecutionId > previous && latest?.status;
            }, { timeout: 15_000, intervals: [100, 250, 500] }).toMatch(/COMPLETED|FAILED|STOPPED/);
            expect(latest.exitCode).toBe('COMPLETED');
            return latest.jobExecutionId;
        };
        const ids = async () => (await json(await call(api, w, 'get', `/documents/${doc.id}`))).documentInstanceSections.map(s => s.id);
        const split = await run('SPLITTER', 'documentSplitterJob');
        const sections = await ids();
        expect(sections.length).toBeGreaterThan(0);
        await run('SPLITTER', 'documentSplitterJob', split);
        expect(await ids()).toEqual(sections);
        const train = await run('TRAINING', 'documentTrainingJob');
        const rerun = await run('TRAINING', 'documentTrainingJob', train);
        const searchable = await searchableIds(api, w);
        for (const document of docs) expect(searchable.has(document.id)).toBe(true);

        const { documentInstanceSections, ...documentInstanceDTO } = await json(await call(api, w, 'get', `/documents/${doc.id}`));
        const [section] = documentInstanceSections;
        await ok(await call(api, w, 'put', `/documents/${doc.id}/sections/${section.id}`, {
            ...section, documentInstanceDTO, sectionValue: 'A new least squares example after editing.',
        }));
        await run('TRAINING', 'documentTrainingJob', rerun);
        expect((await searchableIds(api, w)).has(doc.id)).toBe(true);
    });

    test('concurrent first writes for a section return the same embedding', async ({ api, workspace: w }, testInfo) => {
        await setAutomaticProcessing(api, w, false);
        const doc = await uploadText(api, w, testInfo, 'concurrent');
        await ok(await call(api, w, 'get', `${projectPath(w)}/splitting/training?jobName=SPLITTER&projectId=${w.projectId}`));
        await expectSplit(api, w, doc);
        const { documentInstanceSections } = await json(await call(api, w, 'get', `/documents/${doc.id}`));
        const embed = async () => json(await getSectionEmbedding(api, w.ownerToken, w.projectId, documentInstanceSections[0].id));
        const [first, second] = await Promise.all([embed(), embed()]);
        expect(first.id).toBeTruthy();
        expect(second.id).toBe(first.id);
    });

    test('with automatic processing on, an uploaded document becomes searchable with no further action', async ({ api, workspace: w }, testInfo) => {
        test.setTimeout(150_000);
        await setAutomaticProcessing(api, w, true);
        const document = await uploadText(api, w, testInfo, 'auto-processed');
        await expectSearchable(api, w, document);
    });

    test('with automatic processing off, "Process now" makes the uploaded documents searchable', async ({ api, workspace: w }, testInfo) => {
        test.setTimeout(150_000);
        await setAutomaticProcessing(api, w, false);
        const document = await uploadText(api, w, testInfo, 'processed-by-hand');
        await processNow(api, w);
        await expectSplit(api, w, document);
        await expectSearchable(api, w, document);
    });

    test('a document processed while automatic processing was off is searchable once it is turned on', async ({ api, workspace: w }, testInfo) => {
        test.setTimeout(240_000);
        await setAutomaticProcessing(api, w, false);
        const earlier = await uploadText(api, w, testInfo, 'before-turning-on');
        await processNow(api, w);
        await expectSplit(api, w, earlier);

        await setAutomaticProcessing(api, w, true);
        const later = await uploadText(api, w, testInfo, 'after-turning-on');
        await expectSearchable(api, w, later);
        // the next run went through; nothing the earlier one left half done may stay behind
        await expectSearchable(api, w, earlier);
    });
});

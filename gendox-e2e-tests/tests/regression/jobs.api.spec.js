const fs = require('fs');
const path = require('path');
const target = require('../../config/target');
const { test, expect } = require('../../support/workspace');
const { call, ok, json, projectPath, taskPath, upload, createTask, node } = require('../../support/domain');

const waitForJob = async (api, w, id, expected = 'COMPLETED') => {
    let job;
    await expect.poll(async () => {
        const jobs = await json(await call(api, w, 'get', `${projectPath(w)}/jobs?jobExecutionIdsIn=${id}`));
        job = jobs.content.find(j => j.jobExecutionId === id);
        return job?.status;
    }, { timeout: 180_000, intervals: [100, 250, 500, 1000] }).toMatch(/COMPLETED|FAILED|STOPPED|ABANDONED/);
    expect(job.status, `Job ${id} finished: ${JSON.stringify(job)}`).toBe(expected);
    return job;
};

test.describe('Scheduled task generation', { tag: '@background' }, () => {
    test('Document Insights generates an answer and exports it as CSV', { tag: '@p1' }, async ({ api, workspace: w }) => {
        test.setTimeout(240_000);
        const doc = await upload(api, w);
        const task = await createTask(api, w);
        const document = await node(api, w, task.id, 'DOCUMENT', {
            documentMetadata: { documentTitle: doc.title, insightsSummary: { answerText: 'Previous summary' } },
        }, { documentId: doc.id });
        const question = await node(api, w, task.id, 'QUESTION', { questionTitle: 'Method', message: 'Describe least squares', order: 1, insightConfig: { version: 1, answerMode: 'GENERATED_TEXT' } });
        const other = await node(api, w, task.id, 'QUESTION', { questionTitle: 'Context', message: 'Describe the context', order: 2, insightConfig: { version: 1, answerMode: 'GENERATED_TEXT' } });
        const base = taskPath(w, task.id);
        const generate = async (questionNodeIds, reGenerateExistingAnswers) => {
            const id = await json(await call(api, w, 'post', `${base}/execute`, {
                documentNodeIds: [document.id], questionNodeIds, reGenerateExistingAnswers,
            }));
            await waitForJob(api, w, id);
        };
        const answer = async questionId => {
            const result = await json(await call(api, w, 'post', `${base}/answers/batch`, {
                documentNodeIds: [document.id], questionNodeIds: [questionId],
            }));
            expect(result.content).toHaveLength(1);
            return result.content[0];
        };
        expect(document.nodeValue.documentMetadata.insightsSummary.answerText).toBe('Previous summary');
        await generate([], false);
        const nodes = await json(await call(api, w, 'get', `${base}/task-nodes`));
        expect(nodes.content.find(n => n.id === document.id).nodeValue.documentMetadata.insightsSummary).toBeFalsy();
        const first = await answer(question.id);
        const untouched = await answer(other.id);
        expect(JSON.stringify(first)).toContain('MOCK GEMINI RESPONSE');
        const csv = await ok(await call(api, w, 'get', `${base}/insights/export-csv`));
        expect(await csv.text()).toContain('MOCK GEMINI RESPONSE');

        await generate([question.id], true);
        expect((await answer(question.id)).id).not.toBe(first.id);
        expect((await answer(other.id)).id).toBe(untouched.id);
    });

    test('Insights summarizes available answers even when another document has no sections', { tag: '@p1' }, async ({ api, workspace: w }) => {
        const project = await json(await call(api, w, 'get', projectPath(w)));
        await ok(await call(api, w, 'put', projectPath(w), { ...project, autoTraining: false }));
        const ready = await upload(api, w);
        const pending = await upload(api, w, path.resolve(__dirname, '../../fixtures/formats/sample.pdf'), false);
        const task = await json(await call(api, w, 'post', taskPath(w), {
            projectId: w.projectId, type: 'DOCUMENT_INSIGHTS', title: 'Partial insights', summarizationEnabled: true,
            completionModel: project.projectAgent.completionModel, maxToken: 700, temperature: 0.1, topP: 1,
        }));
        const addDoc = doc => node(api, w, task.id, 'DOCUMENT', { documentMetadata: { documentTitle: doc.title } }, { documentId: doc.id });
        const first = await addDoc(ready);
        const second = await addDoc(pending);
        const question = await node(api, w, task.id, 'QUESTION', {
            questionTitle: 'Method', message: 'Describe least squares', order: 1, insightConfig: { version: 1, answerMode: 'GENERATED_TEXT' },
        });
        const base = taskPath(w, task.id);
        const id = await json(await call(api, w, 'post', `${base}/execute`, {
            documentNodeIds: [first.id, second.id], questionNodeIds: [question.id], reGenerateExistingAnswers: false,
        }));
        await waitForJob(api, w, id, 'FAILED');
        const nodes = await json(await call(api, w, 'get', `${base}/task-nodes`));
        const doc = nodes.content.find(n => n.id === first.id);
        expect(doc.nodeValue.documentMetadata.insightsSummary).toBeTruthy();

        // Without sections, regeneration cannot produce a replacement answer or summary.
        const source = await json(await call(api, w, 'get', `/documents/${ready.id}`));
        for (const section of source.documentInstanceSections) {
            await ok(await call(api, w, 'delete', `/documents/${ready.id}/sections/${section.id}`));
        }
        const again = await json(await call(api, w, 'post', `${base}/execute`, {
            documentNodeIds: [first.id], questionNodeIds: [question.id], reGenerateExistingAnswers: true,
        }));
        await waitForJob(api, w, again, 'FAILED');
        const after = await json(await call(api, w, 'get', `${base}/task-nodes`));
        expect(after.content.filter(n => n.nodeType.name === 'ANSWER')).toHaveLength(0);
        expect(after.content.find(n => n.id === first.id).nodeValue.documentMetadata.insightsSummary).toBeFalsy();
    });

    test('Document Digitization processes a PDF with the mock model and exports the output', { tag: '@p2' }, async ({ api, workspace: w }) => {
        test.setTimeout(240_000);
        const doc = await upload(api, w, path.resolve(__dirname, '../../fixtures/formats/sample.pdf'));
        const task = await createTask(api, w, 'DOCUMENT_DIGITIZATION');
        const document = await node(api, w, task.id, 'DOCUMENT', { documentMetadata: { documentTitle: doc.title } }, { documentId: doc.id });
        const id = await json(await call(api, w, 'post', `${taskPath(w, task.id)}/execute`, { documentNodeIds: [document.id], pageFrom: 1, pageTo: 1, reGenerateExistingAnswers: false }));
        await waitForJob(api, w, id);
        const csv = await ok(await call(api, w, 'get', `${taskPath(w, task.id)}/documents/${document.id}/digitization/export-csv`));
        expect(await csv.text()).toContain('MOCK GEMINI RESPONSE');
    });

    test('failed digitization clears old text on regeneration and a normal retry fills the gap', { tag: '@p1' }, async ({ api, workspace: w }) => {
        const doc = await upload(api, w, path.resolve(__dirname, '../../fixtures/formats/sample.pdf'), false);
        const task = await createTask(api, w, 'DOCUMENT_DIGITIZATION');
        const base = taskPath(w, task.id);
        const document = await node(api, w, task.id, 'DOCUMENT', { documentMetadata: { documentTitle: doc.title } }, { documentId: doc.id });
        const generate = async (regenerate, expected) => {
            const id = await json(await call(api, w, 'post', `${base}/execute`, {
                documentNodeIds: [document.id], reGenerateExistingAnswers: regenerate,
            }));
            return waitForJob(api, w, id, expected);
        };
        const setSchema = structure => call(api, w, 'put', `${base}/task-nodes`, {
            id: document.id, taskId: task.id, documentId: doc.id, nodeType: 'DOCUMENT',
            nodeValue: { documentMetadata: { documentTitle: doc.title, structure } },
        }).then(ok);
        const answers = async () => {
            const nodes = await json(await call(api, w, 'get', `${base}/task-nodes`));
            return nodes.content.filter(n => n.nodeType.name === 'ANSWER').map(n => n.id);
        };

        await generate(false);
        const original = await answers();
        expect(original).toHaveLength(1);
        await generate(false);
        expect(await answers()).toEqual(original);
        await setSchema('{broken json');
        const failed = await generate(true, 'FAILED');
        expect(failed.resumeRequested).toBe(false);
        expect(await answers()).toEqual([]);
        await setSchema('{"type":"object"}');
        await generate(false);
        const replaced = await answers();
        expect(replaced).toHaveLength(1);
        expect(replaced).not.toEqual(original);
    });

    test('digitization skips an unreadable page and an unreadable document, and does the rest', { tag: '@p1' }, async ({ api, workspace: w }, testInfo) => {
        test.setTimeout(240_000);
        const broken = testInfo.outputPath('broken.pdf');
        fs.writeFileSync(broken, '%PDF-1.4\nnot really a PDF');
        const formats = path.resolve(__dirname, '../../fixtures/formats');
        const project = await json(await call(api, w, 'get', projectPath(w)));
        const task = await json(await call(api, w, 'post', taskPath(w), {
            projectId: w.projectId, type: 'DOCUMENT_DIGITIZATION', title: 'Unreadable page',
            completionModel: project.projectAgent.completionModel, maxToken: 700, temperature: 0.1, topP: 1,
            usePageText: false, usePrintedPage: true,
        }));
        const base = taskPath(w, task.id);
        const documents = [];
        for (const file of [broken, `${formats}/corrupt-image-page.pdf`, `${formats}/sample.pdf`]) {
            const doc = await upload(api, w, file, false);
            documents.push(await node(api, w, task.id, 'DOCUMENT', { documentMetadata: { documentTitle: doc.title } }, { documentId: doc.id }));
        }
        const id = await json(await call(api, w, 'post', `${base}/execute`, {
            documentNodeIds: documents.map(d => d.id), reGenerateExistingAnswers: false,
        }));
        await waitForJob(api, w, id, 'FAILED'); // reported as incomplete, with everything readable saved
        const nodes = await json(await call(api, w, 'get', `${base}/task-nodes?size=100`));
        const pages = documents.map(d => nodes.content
            .filter(n => n.nodeType.name === 'ANSWER' && n.nodeValue.nodeDocumentId === d.id)
            .map(n => n.nodeValue.order).sort());
        expect(pages).toEqual([[], [1, 3], [1]]);
    });

    test.describe('Automatic digitization', () => {
        test.use({ workspaceOptions: { organizationId: target.subscribedOrganizationId } }); // needs a paid plan
        test('an unreadable page is left out of the document and the splitter completes', { tag: '@p1' }, async ({ api, workspace: w }) => {
            const project = await json(await call(api, w, 'get', projectPath(w)));
            await ok(await call(api, w, 'put', projectPath(w), {
                ...project, autoTraining: false, projectAgent: { ...project.projectAgent, autoDigitization: true },
            }));
            const doc = await upload(api, w, path.resolve(__dirname, '../../fixtures/formats/corrupt-image-page.pdf'), false);
            await ok(await call(api, w, 'get', `${projectPath(w)}/splitting/training?jobName=SPLITTER&projectId=${w.projectId}`));
            let job;
            await expect.poll(async () => {
                const jobs = await json(await call(api, w, 'get', `${projectPath(w)}/jobs?jobName=documentSplitterJob&sort=jobExecutionId,desc&size=1`));
                job = jobs.content[0];
                return job?.status;
            }, { timeout: 60_000 }).toMatch(/COMPLETED|FAILED|STOPPED/);
            expect(job.exitCode).toBe('COMPLETED');
            const { documentInstanceSections } = await json(await call(api, w, 'get', `/documents/${doc.id}`));
            const text = documentInstanceSections.map(s => s.sectionValue).join('\n');
            expect(text.match(/MOCK GEMINI RESPONSE/g)).toHaveLength(2); // pages 1 and 3
        });
    });

    test('invalid job selection is rejected before a background job starts', { tag: '@p1' }, async ({ api, workspace: w }) => {
        const response = await call(api, w, 'get', `${projectPath(w)}/splitting/training?jobName=DOES_NOT_EXIST&projectId=${w.projectId}`);
        expect(response.status()).toBe(400);
        expect((await response.json()).errorCode).toBe('INVALID_JOB_NAME');
    });
});

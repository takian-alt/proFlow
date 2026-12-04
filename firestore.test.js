const fs = require('node:fs');
const { describe, it, before, after, beforeEach } = require('node:test');
const assert = require('node:assert/strict');
const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds
} = require('@firebase/rules-unit-testing');
const { doc, getDoc, setDoc, deleteDoc, deleteField } = require('firebase/firestore');

const PROJECT_ID = 'gen-lang-client-0246547664';
const EMULATOR_HOST = '127.0.0.1';
const EMULATOR_PORT = 8085;

let testEnv;

before(async () => {
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      host: EMULATOR_HOST,
      port: EMULATOR_PORT,
      rules: fs.readFileSync('firestore.rules', 'utf8')
    }
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  await testEnv.clearFirestore();
});

describe('neuroFlow Firestore Security Rules', () => {
  it('denies unauthenticated reads and writes', async () => {
    const anonDb = testEnv.unauthenticatedContext().firestore();
    await assertFails(getDoc(doc(anonDb, 'users/alice')));
    await assertFails(setDoc(doc(anonDb, 'users/alice'), { uid: 'alice', latestBackupId: 'b1' }));
    await assertFails(setDoc(doc(anonDb, 'users/alice/backups/b1'), {
      backupId: 'b1',
      createdAt: 1000
    }));
  });

  it('allows owner to write backup metadata, entity subcollections, preferences, and user index', async () => {
    const aliceDb = testEnv.authenticatedContext('alice', { email: 'alice@example.com' }).firestore();

    await assertSucceeds(setDoc(doc(aliceDb, 'users/alice/backups/b1'), {
      backupId: 'b1',
      userId: 'alice',
      createdAt: 1700000000000,
      isComplete: false,
      taskCount: 1,
      goalCount: 1
    }));

    await assertSucceeds(setDoc(doc(aliceDb, 'users/alice/backups/b1/tasks/t1'), {
      id: 't1',
      title: 'Deep Focus Session',
      goalSortOrder: 0,
      userSchedulingRating: 1
    }));

    await assertSucceeds(setDoc(doc(aliceDb, 'users/alice/backups/b1/goals/g1'), {
      id: 'g1',
      title: 'Ship Release',
      dependsOnGoalIds: ''
    }));

    await assertSucceeds(setDoc(doc(aliceDb, 'users/alice/backups/b1/eventReminders/r1'), {
      id: 'r1',
      title: 'Final Exam',
      eventDateMillis: 1700000000000
    }));

    await assertSucceeds(setDoc(doc(aliceDb, 'users/alice/backups/b1/preferences/data'), {
      deadlinesSoundProfile: 'URGENT_BEACON',
      notificationHeadsUpEnabled: 'true'
    }));

    await assertSucceeds(setDoc(doc(aliceDb, 'users/alice/backups/b1/meta/info'), {
      backupId: 'b1',
      userId: 'alice',
      createdAt: 1700000000000,
      isComplete: true
    }));

    await assertSucceeds(setDoc(doc(aliceDb, 'users/alice'), {
      uid: 'alice',
      latestBackupId: 'b1',
      updatedAt: 1700000000000,
      backups: [{ backupId: 'b1', createdAt: 1700000000000 }]
    }, { merge: true }));

    const snap = await assertSucceeds(getDoc(doc(aliceDb, 'users/alice')));
    assert.equal(snap.data().latestBackupId, 'b1');
  });

  it('allows owner to delete backup documents and clear latestBackupId with deleteField()', async () => {
    const aliceDb = testEnv.authenticatedContext('alice').firestore();

    await assertSucceeds(setDoc(doc(aliceDb, 'users/alice'), {
      uid: 'alice',
      latestBackupId: 'b1',
      backups: [{ backupId: 'b1', createdAt: 100 }]
    }));
    await assertSucceeds(setDoc(doc(aliceDb, 'users/alice/backups/b1'), {
      backupId: 'b1',
      createdAt: 100
    }));

    await assertSucceeds(deleteDoc(doc(aliceDb, 'users/alice/backups/b1')));
    await assertSucceeds(setDoc(doc(aliceDb, 'users/alice'), {
      latestBackupId: deleteField(),
      backups: []
    }, { merge: true }));
  });

  it('blocks cross-user reads, writes, and deletes', async () => {
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      const adminDb = ctx.firestore();
      await setDoc(doc(adminDb, 'users/alice'), { uid: 'alice', latestBackupId: 'b1' });
      await setDoc(doc(adminDb, 'users/alice/backups/b1'), { backupId: 'b1', createdAt: 1000 });
      await setDoc(doc(adminDb, 'users/alice/backups/b1/tasks/t1'), { id: 't1', title: 'Secret' });
    });

    const bobDb = testEnv.authenticatedContext('bob', { email: 'bob@example.com' }).firestore();
    await assertFails(getDoc(doc(bobDb, 'users/alice')));
    await assertFails(getDoc(doc(bobDb, 'users/alice/backups/b1/tasks/t1')));
    await assertFails(setDoc(doc(bobDb, 'users/alice/backups/b1/tasks/t2'), { id: 't2', title: 'Hijack' }));
    await assertFails(deleteDoc(doc(bobDb, 'users/alice/backups/b1')));
  });

  it('rejects malformed documents and spoofed IDs', async () => {
    const aliceDb = testEnv.authenticatedContext('alice').firestore();

    await assertFails(setDoc(doc(aliceDb, 'users/alice'), { uid: 'bob' }));
    await assertFails(setDoc(doc(aliceDb, 'users/alice/backups/b1'), {
      backupId: 'wrong-id',
      createdAt: 1000
    }));
    await assertFails(setDoc(doc(aliceDb, 'users/alice/backups/b1/tasks/t1'), {
      id: 't1'
      // missing title
    }));
    await assertFails(setDoc(doc(aliceDb, 'users/alice/backups/b1/eventReminders/r1'), {
      id: 'r1',
      title: 'Missing date'
    }));
    await assertFails(setDoc(doc(aliceDb, 'users/alice/backups/b1/unknownCollection/x1'), {
      foo: 'bar'
    }));
  });
});

#ifndef THORTRACKER_DECK_RECOVERY_H_
#define THORTRACKER_DECK_RECOVERY_H_

/* One writer for the working/previous pair and the shared WAV spool. Close the
 * returned descriptor to release it. The kernel also releases it on a crash. */
int tt_claim_recovery(const char *path);
#endif

/*
 * Copyright (C) 2016 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.deskclock.ringtone;

import android.app.Dialog;
import android.app.DialogFragment;
import android.app.FragmentManager;
import android.app.LoaderManager;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.Loader;
import android.database.Cursor;
import android.media.AudioManager;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.AsyncTask;
import android.os.Bundle;
import android.provider.MediaStore;
import androidx.annotation.VisibleForTesting;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

import com.android.deskclock.BaseActivity;
import com.android.deskclock.DropShadowController;
import com.android.deskclock.ItemAdapter;
import com.android.deskclock.ItemAdapter.OnItemClickedListener;
import com.android.deskclock.LogUtils;
import com.android.deskclock.R;
import com.android.deskclock.RingtonePreviewKlaxon;
import com.android.deskclock.actionbarmenu.MenuItemControllerFactory;
import com.android.deskclock.actionbarmenu.NavUpMenuItemController;
import com.android.deskclock.actionbarmenu.OptionsMenuManager;
import com.android.deskclock.alarms.AlarmUpdateHandler;
import com.android.deskclock.data.DataModel;
import com.android.deskclock.provider.Alarm;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION;
import static android.media.RingtoneManager.TYPE_ALARM;
import static android.provider.OpenableColumns.DISPLAY_NAME;
import static com.android.deskclock.ItemAdapter.ItemViewHolder.Factory;
import static com.android.deskclock.ringtone.AddCustomRingtoneViewHolder.VIEW_TYPE_ADD_NEW;
import static com.android.deskclock.ringtone.HeaderViewHolder.VIEW_TYPE_ITEM_HEADER;
import static com.android.deskclock.ringtone.RingtoneViewHolder.VIEW_TYPE_CUSTOM_SOUND;
import static com.android.deskclock.ringtone.RingtoneViewHolder.VIEW_TYPE_SYSTEM_SOUND;

/**
 * This activity presents a set of ringtones from which the user may select one or more. The set includes:
 * <ul>
 *     <li>system ringtones from the Android framework</li>
 *     <li>a ringtone representing pure silence</li>
 *     <li>a ringtone representing a default ringtone</li>
 *     <li>user-selected audio files available as ringtones</li>
 * </ul>
 */
public class RingtonePickerActivity extends BaseActivity
        implements LoaderManager.LoaderCallbacks<List<ItemAdapter.ItemHolder<Uri>>> {

    /** Key to an extra that defines resource id to the title of this activity. */
    private static final String EXTRA_TITLE = "extra_title";

    /** Key to an extra that identifies the alarm to which the selected ringtone is attached. */
    private static final String EXTRA_ALARM_ID = "extra_alarm_id";

    /**
     * Key to an extra that identifies a single selected ringtone.
     * @deprecated Use {@link #EXTRA_RINGTONE_URIS} for multiple ringtones.
     */
    @Deprecated
    private static final String EXTRA_RINGTONE_URI = "extra_ringtone_uri";

    /** Key to an extra that identifies the selected ringtones (multiple). */
    private static final String EXTRA_RINGTONE_URIS = "extra_ringtone_uris";

    /** Key to an extra that enables/disables multi-select mode. */
    private static final String EXTRA_MULTI_SELECT = "extra_multi_select";

    /** Key to an extra that defines the uri representing the default ringtone. */
    private static final String EXTRA_DEFAULT_RINGTONE_URI = "extra_default_ringtone_uri";

    /** Key to an extra that defines the name of the default ringtone. */
    private static final String EXTRA_DEFAULT_RINGTONE_NAME = "extra_default_ringtone_name";

    /** Key to an instance state value indicating if the selected ringtone is currently playing. */
    private static final String STATE_KEY_PLAYING = "extra_is_playing";

    /** The controller that shows the drop shadow when content is not scrolled to the top. */
    private DropShadowController mDropShadowController;

    /** Generates the items in the activity context menu. */
    private OptionsMenuManager mOptionsMenuManager;

    /** Displays a set of selectable ringtones. */
    private RecyclerView mRecyclerView;

    /** Stores the set of ItemHolders that wrap the selectable ringtones. */
    private ItemAdapter<ItemAdapter.ItemHolder<Uri>> mRingtoneAdapter;

    /** The title of the default ringtone. */
    private String mDefaultRingtoneTitle;

    /** The uri of the default ringtone. */
    private Uri mDefaultRingtoneUri;

    /**
     * The uri of a single selected ringtone (for backward compatibility).
     * @deprecated Use {@link #mSelectedRingtoneUris} instead.
     */
    @Deprecated
    private Uri mSelectedRingtoneUri;

    /** The uris of the selected ringtones (supports multiple). */
    private ArrayList<Uri> mSelectedRingtoneUris = new ArrayList<>();

    /** Whether multi-select mode is enabled. */
    private boolean mMultiSelectEnabled = true;

    /** {@code true} indicates the {@link #mSelectedRingtoneUris} must be played after data load. */
    private boolean mIsPlaying;

    /** Identifies the alarm to receive the selected ringtone; -1 indicates there is no alarm. */
    private long mAlarmId;

    /** The location of the custom ringtone to be removed. */
    private int mIndexOfRingtoneToRemove = RecyclerView.NO_POSITION;

    /**
     * @return an intent that launches the ringtone picker to edit the ringtone of the given
     *      {@code alarm} with multi-select enabled
     */
    public static Intent createAlarmRingtonePickerIntent(Context context, Alarm alarm) {
        return createAlarmRingtonePickerIntent(context, alarm, true /* multiSelect */);
    }

    /**
     * @return an intent that launches the ringtone picker to edit the ringtone of the given
     *      {@code alarm}
     * @param context the context
     * @param alarm the alarm to edit
     * @param multiSelect whether to enable multi-select mode
     */
    public static Intent createAlarmRingtonePickerIntent(Context context, Alarm alarm,
                                                         boolean multiSelect) {
        Intent intent = new Intent(context, RingtonePickerActivity.class)
                .putExtra(EXTRA_TITLE, R.string.alarm_sound)
                .putExtra(EXTRA_ALARM_ID, alarm.id)
                .putExtra(EXTRA_DEFAULT_RINGTONE_URI, RingtoneManager.getDefaultUri(TYPE_ALARM))
                .putExtra(EXTRA_DEFAULT_RINGTONE_NAME, R.string.default_alarm_ringtone_title)
                .putExtra(EXTRA_MULTI_SELECT, multiSelect);

        if (alarm.alerts != null && !alarm.alerts.isEmpty()) {
            intent.putParcelableArrayListExtra(EXTRA_RINGTONE_URIS, alarm.alerts);intent.putExtra(EXTRA_RINGTONE_URI, alarm.alerts.get(0));
        } else if (alarm.alert != null) {
            ArrayList<Uri> uris = new ArrayList<>();
            uris.add(alarm.alert);
            intent.putParcelableArrayListExtra(EXTRA_RINGTONE_URIS, uris);
            intent.putExtra(EXTRA_RINGTONE_URI, alarm.alert);
        }

        return intent;
    }

    /**
     * @return an intent that launches the ringtone picker with a single ringtone pre-selected
     * @deprecated Use {@link #createAlarmRingtonePickerIntent(Context, Alarm)} instead.
     */
    @Deprecated
    public static Intent createAlarmRingtonePickerIntentSingle(Context context, Alarm alarm) {
        return createAlarmRingtonePickerIntent(context, alarm, false /* multiSelect */);
    }

    /**
     * @return an intent that launches the ringtone picker to edit the ringtone of all timers
     */
    public static Intent createTimerRingtonePickerIntent(Context context) {
        final DataModel dataModel = DataModel.getDataModel();

        ArrayList<Uri> timerRingtones = new ArrayList<>();
        timerRingtones.add(dataModel.getTimerRingtoneUri());

        return new Intent(context, RingtonePickerActivity.class)
                .putExtra(EXTRA_TITLE, R.string.timer_sound)
                .putExtra(EXTRA_MULTI_SELECT, false)
                .putParcelableArrayListExtra(EXTRA_RINGTONE_URIS, timerRingtones)
                .putExtra(EXTRA_RINGTONE_URI, dataModel.getTimerRingtoneUri())
                .putExtra(EXTRA_DEFAULT_RINGTONE_URI, dataModel.getDefaultTimerRingtoneUri())
                .putExtra(EXTRA_DEFAULT_RINGTONE_NAME, R.string.default_timer_ringtone_title);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.ringtone_picker);
        setVolumeControlStream(AudioManager.STREAM_ALARM);

        mOptionsMenuManager = new OptionsMenuManager();
        mOptionsMenuManager.addMenuItemController(new NavUpMenuItemController(this))
                .addMenuItemController(MenuItemControllerFactory.getInstance()
                        .buildMenuItemControllers(this));

        final Context context = getApplicationContext();
        final Intent intent = getIntent();

        mMultiSelectEnabled = intent.getBooleanExtra(EXTRA_MULTI_SELECT, true);

        if (savedInstanceState != null) {
            mIsPlaying = savedInstanceState.getBoolean(STATE_KEY_PLAYING);
            mSelectedRingtoneUris = savedInstanceState.getParcelableArrayList(EXTRA_RINGTONE_URIS);
            if (mSelectedRingtoneUris == null) {
                mSelectedRingtoneUris = new ArrayList<>();
                Uri singleUri = savedInstanceState.getParcelable(EXTRA_RINGTONE_URI);
                if (singleUri != null) {
                    mSelectedRingtoneUris.add(singleUri);
                }
            }
            mSelectedRingtoneUri = mSelectedRingtoneUris.isEmpty() ? null : mSelectedRingtoneUris.get(0);
        }

        if (mSelectedRingtoneUris == null || mSelectedRingtoneUris.isEmpty()) {
            ArrayList<Uri> intentUris = intent.getParcelableArrayListExtra(EXTRA_RINGTONE_URIS);
            if (intentUris != null && !intentUris.isEmpty()) {
                mSelectedRingtoneUris = new ArrayList<>(intentUris);
            } else {
                mSelectedRingtoneUris = new ArrayList<>();
                Uri singleUri = intent.getParcelableExtra(EXTRA_RINGTONE_URI);
                if (singleUri != null) {
                    mSelectedRingtoneUris.add(singleUri);
                }
            }
            mSelectedRingtoneUri = mSelectedRingtoneUris.isEmpty() ? null : mSelectedRingtoneUris.get(0);
        }

        mAlarmId = intent.getLongExtra(EXTRA_ALARM_ID, -1);
        mDefaultRingtoneUri = intent.getParcelableExtra(EXTRA_DEFAULT_RINGTONE_URI);
        final int defaultRingtoneTitleId = intent.getIntExtra(EXTRA_DEFAULT_RINGTONE_NAME, 0);
        mDefaultRingtoneTitle = context.getString(defaultRingtoneTitleId);

        final LayoutInflater inflater = getLayoutInflater();
        final OnItemClickedListener listener = new ItemClickWatcher();
        final Factory ringtoneFactory = new RingtoneViewHolder.Factory(inflater);
        final Factory headerFactory = new HeaderViewHolder.Factory(inflater);
        final Factory addNewFactory = new AddCustomRingtoneViewHolder.Factory(inflater);
        mRingtoneAdapter = new ItemAdapter<>();
        mRingtoneAdapter.withViewTypes(headerFactory, null, VIEW_TYPE_ITEM_HEADER)
                .withViewTypes(addNewFactory, listener, VIEW_TYPE_ADD_NEW)
                .withViewTypes(ringtoneFactory, listener, VIEW_TYPE_SYSTEM_SOUND)
                .withViewTypes(ringtoneFactory, listener, VIEW_TYPE_CUSTOM_SOUND);

        mRecyclerView = (RecyclerView) findViewById(R.id.ringtone_content);
        mRecyclerView.setLayoutManager(new LinearLayoutManager(context));
        mRecyclerView.setAdapter(mRingtoneAdapter);
        mRecyclerView.setItemAnimator(null);

        mRecyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(RecyclerView recyclerView, int newState) {
                if (mIndexOfRingtoneToRemove != RecyclerView.NO_POSITION) {
                    closeContextMenu();
                }
            }
        });

        final int titleResourceId = intent.getIntExtra(EXTRA_TITLE, 0);
        setTitle(context.getString(titleResourceId));

        getLoaderManager().initLoader(0 /* id */, null /* args */, this /* callback */);

        registerForContextMenu(mRecyclerView);
    }

    @Override
    protected void onResume() {
        super.onResume();

        final View dropShadow = findViewById(R.id.drop_shadow);
        mDropShadowController = new DropShadowController(dropShadow, mRecyclerView);
    }

    @Override
    protected void onPause() {
        mDropShadowController.stop();
        mDropShadowController = null;

        if (!mSelectedRingtoneUris.isEmpty()) {
            if (mAlarmId != -1) {
                final Context context = getApplicationContext();
                final ContentResolver cr = getContentResolver();
                final ArrayList<Uri> selectedUris = new ArrayList<>(mSelectedRingtoneUris);

                // Start a background task to fetch the alarm whose ringtone must be updated.
                new AsyncTask<Void, Void, Alarm>() {
                    @Override
                    protected Alarm doInBackground(Void... parameters) {
                        final Alarm alarm = Alarm.getAlarm(cr, mAlarmId);
                        if (alarm != null) {
                            alarm.alerts = selectedUris;
                            alarm.alert = selectedUris.isEmpty() ? null : selectedUris.get(0);
                        }
                        return alarm;
                    }

                    @Override
                    protected void onPostExecute(Alarm alarm) {
                        if (alarm != null && !alarm.alerts.isEmpty()) {
                            // Update the default ringtone for future new alarms.
                            DataModel.getDataModel().setDefaultAlarmRingtoneUri(alarm.alerts.get(0));

                            // Start a second background task to persist the updated alarm.
                            new AlarmUpdateHandler(context, null, null)
                                    .asyncUpdateAlarm(alarm, false, true);
                        }
                    }
                }.execute();
            } else {
                if (!mSelectedRingtoneUris.isEmpty()) {
                    DataModel.getDataModel().setTimerRingtoneUri(mSelectedRingtoneUris.get(0));
                }
            }
        }

        super.onPause();
    }

    @Override
    protected void onStop() {
        if (!isChangingConfigurations()) {
            stopCurrentlyPlayingRingtone();
        }
        super.onStop();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);

        outState.putBoolean(STATE_KEY_PLAYING, mIsPlaying);
        outState.putParcelableArrayList(EXTRA_RINGTONE_URIS, mSelectedRingtoneUris);
        outState.putParcelable(EXTRA_RINGTONE_URI,
                mSelectedRingtoneUris.isEmpty() ? null : mSelectedRingtoneUris.get(0));
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        mOptionsMenuManager.onCreateOptionsMenu(menu);
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        mOptionsMenuManager.onPrepareOptionsMenu(menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        return mOptionsMenuManager.onOptionsItemSelected(item) || super.onOptionsItemSelected(item);
    }

    @Override
    public Loader<List<ItemAdapter.ItemHolder<Uri>>> onCreateLoader(int id, Bundle args) {
        return new RingtoneLoader(getApplicationContext(), mDefaultRingtoneUri,
                mDefaultRingtoneTitle);
    }

    @Override
    public void onLoadFinished(Loader<List<ItemAdapter.ItemHolder<Uri>>> loader,
                               List<ItemAdapter.ItemHolder<Uri>> itemHolders) {
        // Update the adapter with fresh data.
        mRingtoneAdapter.setItems(itemHolders);

        // Loop through all selected URIs and select them
        for (Uri uri : mSelectedRingtoneUris) {
            final RingtoneHolder toSelect = getRingtoneHolder(uri);
            if (toSelect != null) {
                toSelect.setSelected(true);
                toSelect.notifyItemChanged();
            }
        }

        // Play first selected ringtone if playing
        if (mIsPlaying && !mSelectedRingtoneUris.isEmpty()) {
            final RingtoneHolder firstSelected = getRingtoneHolder(mSelectedRingtoneUris.get(0));
            if (firstSelected != null) {
                startPlayingRingtone(firstSelected);
            }
        }
        syncSelectedRingtoneUri();
    }

    @Override
    public void onLoaderReset(Loader<List<ItemAdapter.ItemHolder<Uri>>> loader) {}

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (resultCode != RESULT_OK || data == null) {
            return;
        }

        // Bail if the permission to read (playback) the audio at the uri was not granted.
        final int flags = data.getFlags() & FLAG_GRANT_READ_URI_PERMISSION;
        if (flags != FLAG_GRANT_READ_URI_PERMISSION) {
            return;
        }

        // Get all selected URIs and process each one
        new AddCustomRingtoneTask(getSelectedUris(data)).execute();
    }

    private List<Uri> getSelectedUris(Intent data) {
        List<Uri> uris = new ArrayList<>();

        if (data.getClipData() != null) {
            ClipData clipData = data.getClipData();
            for (int i = 0; i < clipData.getItemCount(); i++) {
                uris.add(clipData.getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }

        return uris;
    }

    @Override
    public boolean onContextItemSelected(MenuItem item) {
        // Find the ringtone to be removed.
        final List<ItemAdapter.ItemHolder<Uri>> items = mRingtoneAdapter.getItems();
        final RingtoneHolder toRemove = (RingtoneHolder) items.get(mIndexOfRingtoneToRemove);
        mIndexOfRingtoneToRemove = RecyclerView.NO_POSITION;

        // Launch the confirmation dialog.
        final FragmentManager manager = getFragmentManager();
        final boolean hasPermissions = toRemove.hasPermissions();
        ConfirmRemoveCustomRingtoneDialogFragment.show(manager, toRemove.getUri(), hasPermissions);
        return true;
    }

    private RingtoneHolder getRingtoneHolder(Uri uri) {
        for (ItemAdapter.ItemHolder<Uri> itemHolder : mRingtoneAdapter.getItems()) {
            if (itemHolder instanceof RingtoneHolder) {
                final RingtoneHolder ringtoneHolder = (RingtoneHolder) itemHolder;
                if (ringtoneHolder.getUri().equals(uri)) {
                    return ringtoneHolder;
                }
            }
        }

        return null;
    }

    /**
     * @return the single selected ringtone holder (first one if multiple selected)
     * @deprecated Use {@link #getSelectedRingtoneHolders()} instead.
     */
    @Deprecated
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    RingtoneHolder getSelectedRingtoneHolder() {
        return mSelectedRingtoneUris.isEmpty() ? null : getRingtoneHolder(mSelectedRingtoneUris.get(0));
    }

    /**
     * @return all selected ringtone holders
     */
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    List<RingtoneHolder> getSelectedRingtoneHolders() {
        List<RingtoneHolder> selectedHolders = new ArrayList<>();
        for (Uri uri : mSelectedRingtoneUris) {
            RingtoneHolder holder = getRingtoneHolder(uri);
            if (holder != null) {
                selectedHolders.add(holder);
            }
        }
        return selectedHolders;
    }

    /**
     * Syncs the deprecated mSelectedRingtoneUri field with mSelectedRingtoneUris list.
     */
    private void syncSelectedRingtoneUri() {
        mSelectedRingtoneUri = mSelectedRingtoneUris.isEmpty() ? null : mSelectedRingtoneUris.get(0);
    }

    /**
     * Toggles selection of the ringtone (for multi-select mode).
     *
     * @param ringtone the ringtone to toggle
     */
    private void toggleRingtoneSelection(RingtoneHolder ringtone) {
        if (ringtone.isSelected()) {
            // Deselect
            ringtone.setSelected(false);
            mSelectedRingtoneUris.remove(ringtone.getUri());
            stopPlayingRingtone(ringtone, false);
        } else {
            // Select
            ringtone.setSelected(true);
            mSelectedRingtoneUris.add(ringtone.getUri());
            startPlayingRingtone(ringtone);
        }
        ringtone.notifyItemChanged();
        syncSelectedRingtoneUri();
    }

    /**
     * Selects a single ringtone (for single-select mode).
     * Deselects any previously selected ringtones.
     *
     * @param ringtone the ringtone to select
     */
    private void selectSingleRingtone(RingtoneHolder ringtone) {
        // Deselect all currently selected
        for (RingtoneHolder holder : getSelectedRingtoneHolders()) {
            if (holder != ringtone) {
                holder.setSelected(false);
                holder.notifyItemChanged();
            }
        }
        mSelectedRingtoneUris.clear();

        // Select the new one
        ringtone.setSelected(true);
        mSelectedRingtoneUris.add(ringtone.getUri());
        ringtone.notifyItemChanged();

        startPlayingRingtone(ringtone);
        syncSelectedRingtoneUri();
    }

    /**
     * Stops any currently playing ringtone.
     */
    private void stopCurrentlyPlayingRingtone() {
        for (ItemAdapter.ItemHolder<Uri> itemHolder : mRingtoneAdapter.getItems()) {
            if (itemHolder instanceof RingtoneHolder) {
                final RingtoneHolder ringtoneHolder = (RingtoneHolder) itemHolder;
                if (ringtoneHolder.isPlaying()) {
                    RingtonePreviewKlaxon.stop(this);
                    ringtoneHolder.setPlaying(false);
                    ringtoneHolder.notifyItemChanged();
                }
            }
        }
        mIsPlaying = false;
    }

    /**
     * The given {@code ringtone} will be selected as a side-effect of playing the ringtone.
     *
     * @param ringtone the ringtone to be played
     */
    private void startPlayingRingtone(RingtoneHolder ringtone) {
        stopCurrentlyPlayingRingtone();

        if (!ringtone.isPlaying() && !ringtone.isSilent()) {
            RingtonePreviewKlaxon.start(getApplicationContext(), ringtone.getUri());
            ringtone.setPlaying(true);
            mIsPlaying = true;
        }
        ringtone.notifyItemChanged();
    }

    /**
     * @param ringtone the ringtone to stop playing
     * @param deselect {@code true} indicates the ringtone should also be deselected;
     *      {@code false} indicates its selection state should remain unchanged
     */
    private void stopPlayingRingtone(RingtoneHolder ringtone, boolean deselect) {
        if (ringtone == null) {
            return;
        }

        if (ringtone.isPlaying()) {
            RingtonePreviewKlaxon.stop(this);
            ringtone.setPlaying(false);
            mIsPlaying = false;
        }
        if (deselect && ringtone.isSelected()) {
            ringtone.setSelected(false);
            mSelectedRingtoneUris.remove(ringtone.getUri());
            syncSelectedRingtoneUri();
        }
        ringtone.notifyItemChanged();
    }

    /**
     * Proceeds with removing the custom ringtone with the given uri.
     *
     * @param toRemove identifies the custom ringtone to be removed
     */
    private void removeCustomRingtone(Uri toRemove) {
        new RemoveCustomRingtoneTask(toRemove).execute();
    }

    /**
     * This DialogFragment informs the user of the side-effects of removing a custom ringtone while
     * it is in use by alarms and/or timers and prompts them to confirm the removal.
     */
    public static class ConfirmRemoveCustomRingtoneDialogFragment extends DialogFragment {

        private static final String ARG_RINGTONE_URI_TO_REMOVE = "arg_ringtone_uri_to_remove";
        private static final String ARG_RINGTONE_HAS_PERMISSIONS = "arg_ringtone_has_permissions";

        static void show(FragmentManager manager, Uri toRemove, boolean hasPermissions) {
            if (manager.isDestroyed()) {
                return;
            }

            final Bundle args = new Bundle();
            args.putParcelable(ARG_RINGTONE_URI_TO_REMOVE, toRemove);
            args.putBoolean(ARG_RINGTONE_HAS_PERMISSIONS, hasPermissions);

            final DialogFragment fragment = new ConfirmRemoveCustomRingtoneDialogFragment();
            fragment.setArguments(args);
            fragment.setCancelable(hasPermissions);
            fragment.show(manager, "confirm_ringtone_remove");
        }

        @Override
        public Dialog onCreateDialog(Bundle savedInstanceState) {
            final Bundle arguments = getArguments();
            final Uri toRemove = arguments.getParcelable(ARG_RINGTONE_URI_TO_REMOVE);

            final DialogInterface.OnClickListener okListener =
                    new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            ((RingtonePickerActivity) getActivity()).removeCustomRingtone(toRemove);
                        }
                    };

            if (arguments.getBoolean(ARG_RINGTONE_HAS_PERMISSIONS)) {
                return new AlertDialog.Builder(getActivity())
                        .setPositiveButton(R.string.remove_sound, okListener)
                        .setNegativeButton(android.R.string.cancel, null /* listener */)
                        .setMessage(R.string.confirm_remove_custom_ringtone)
                        .create();
            } else {
                return new AlertDialog.Builder(getActivity())
                        .setPositiveButton(R.string.remove_sound, okListener)
                        .setMessage(R.string.custom_ringtone_lost_permissions)
                        .create();
            }
        }
    }

    /**
     * This click handler alters selection and playback of ringtones. It also launches the system
     * file chooser to search for openable audio files that may serve as ringtones.
     */
    private class ItemClickWatcher implements OnItemClickedListener {
        @Override
        public void onItemClicked(ItemAdapter.ItemViewHolder<?> viewHolder, int id) {
            switch (id) {
                case AddCustomRingtoneViewHolder.CLICK_ADD_NEW:
                    stopCurrentlyPlayingRingtone();
                    startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                            .setType("audio/*"), 0);
                    break;

                case RingtoneViewHolder.CLICK_NORMAL:
                    final RingtoneHolder clickedRingtone = (RingtoneHolder) viewHolder.getItemHolder();

                    if (mMultiSelectEnabled) {
                        toggleRingtoneSelection(clickedRingtone);
                    } else {
                        final RingtoneHolder oldSelection = getSelectedRingtoneHolder();

                        if (oldSelection == clickedRingtone) {
                            // Tapping the existing selection toggles playback
                            if (clickedRingtone.isPlaying()) {
                                stopPlayingRingtone(clickedRingtone, false);
                            } else {
                                startPlayingRingtone(clickedRingtone);
                            }
                        } else {
                            // Tapping a new selection changes the selection and playback
                            selectSingleRingtone(clickedRingtone);
                        }
                    }
                    break;

                case RingtoneViewHolder.CLICK_LONG_PRESS:
                    mIndexOfRingtoneToRemove = viewHolder.getAdapterPosition();
                    break;

                case RingtoneViewHolder.CLICK_NO_PERMISSIONS:
                    ConfirmRemoveCustomRingtoneDialogFragment.show(getFragmentManager(),
                            ((RingtoneHolder) viewHolder.getItemHolder()).getUri(), false);
                    break;
            }
        }
    }

    /**
     * This task locates a displayable string in the background that is fit for use as the title of
     * the audio content. It adds a custom ringtone using the uri and title on the main thread.
     */
    private final class AddCustomRingtoneTask extends AsyncTask<Void, Void, ContentValues> {

        private final List<Uri> mUris;
        private final Context mContext;

        private AddCustomRingtoneTask(List<Uri> uris) {
            mUris = uris;
            mContext = getApplicationContext();
        }

        @Override
        protected ContentValues doInBackground(Void... voids) {
            final ContentResolver contentResolver = mContext.getContentResolver();
            ContentValues values = new ContentValues();
            for(Uri uri: mUris) {
                // Take the long-term permission to read (playback) the audio at the uri.
                contentResolver.takePersistableUriPermission(uri, FLAG_GRANT_READ_URI_PERMISSION);

                try (Cursor cursor = contentResolver.query(uri, null, null, null, null)) {
                    if (cursor != null && cursor.moveToFirst()) {
                        // If the file was a media file, return its title.
                        final int titleIndex = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE);
                        if (titleIndex != -1) {
                            values.put(uri.toString(), cursor.getString(titleIndex));
                            continue;
                        }

                        // If the file was a simple openable, return its display name.
                        final int displayNameIndex = cursor.getColumnIndex(DISPLAY_NAME);
                        if (displayNameIndex != -1) {
                            String title = cursor.getString(displayNameIndex);
                            final int dotIndex = title.lastIndexOf(".");
                            if (dotIndex > 0) {
                                title = title.substring(0, dotIndex);
                            }
                            values.put(uri.toString(), title);
                            continue;
                        }
                    } else {
                        LogUtils.e("No ringtone for uri: %s", uri);
                    }
                } catch (Exception e) {
                    LogUtils.e("Unable to locate title for custom ringtone: " + uri, e);
                }

                values.put(uri.toString(), mContext.getString(R.string.unknown_ringtone_title));
            }

            return values;
        }

        @Override
        protected void onPostExecute(ContentValues values) {
            Set<Map.Entry<String, Object>> s=values.valueSet();
            Iterator itr = s.iterator();


            while(itr.hasNext()) {
                Map.Entry<String, Object> me = (Map.Entry<String, Object>) itr.next();
                String uri = me.getKey();
                String title = me.getValue().toString();

                // Add the new custom ringtone to the data model.
                DataModel.getDataModel().addCustomRingtone(Uri.parse(uri), title);

                // Add to list instead of replacing single value
                mSelectedRingtoneUris.add(Uri.parse(uri));
                syncSelectedRingtoneUri();
            }

            // Reload the data to reflect the change in the UI.
            getLoaderManager().restartLoader(0 /* id */, null /* args */,
                    RingtonePickerActivity.this /* callback */);
        }
    }

    /**
     * Removes a custom ringtone with the given uri. Taking this action has side-effects because
     * all alarms that use the custom ringtone are reassigned to the Android system default alarm
     * ringtone. If the application's default alarm ringtone is being removed, it is reset to the
     * Android system default alarm ringtone. If the application's timer ringtone is being removed,
     * it is reset to the application's default timer ringtone.
     */
    private final class RemoveCustomRingtoneTask extends AsyncTask<Void, Void, Void> {

        private final Uri mRemoveUri;
        private Uri mSystemDefaultRingtoneUri;

        private RemoveCustomRingtoneTask(Uri removeUri) {
            mRemoveUri = removeUri;
        }

        @Override
        protected Void doInBackground(Void... voids) {
            mSystemDefaultRingtoneUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);

            // Update all alarms that have this ringtone in their list
            final ContentResolver cr = getContentResolver();
            final List<Alarm> alarms = Alarm.getAlarms(cr, null);
            for (Alarm alarm : alarms) {
                boolean needsUpdate = false;

                if (alarm.alerts != null && alarm.alerts.contains(mRemoveUri)) {
                    alarm.alerts.remove(mRemoveUri);
                    needsUpdate = true;
                    if (alarm.alerts.isEmpty()) {
                        alarm.alerts.add(mSystemDefaultRingtoneUri);
                    }
                    alarm.alert = alarm.alerts.isEmpty() ? null : alarm.alerts.get(0);
                } else if (mRemoveUri.equals(alarm.alert)) {
                    alarm.alert = mSystemDefaultRingtoneUri;
                    if (alarm.alerts == null) {
                        alarm.alerts = new ArrayList<>();
                    }
                    alarm.alerts.clear();
                    alarm.alerts.add(mSystemDefaultRingtoneUri);
                    needsUpdate = true;
                }

                if (needsUpdate) {
                    // Start a second background task to persist the updated alarm.
                    new AlarmUpdateHandler(RingtonePickerActivity.this, null, null)
                            .asyncUpdateAlarm(alarm, false, true);
                }
            }

            try {
                // Release the permission to read (playback) the audio at the uri.
                cr.releasePersistableUriPermission(mRemoveUri, FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException ignore) {
                // If the file was already deleted from the file system, a SecurityException is
                // thrown indicating this app did not hold the read permission being released.
                LogUtils.w("SecurityException while releasing read permission for " + mRemoveUri);
            }

            return null;
        }

        @Override
        protected void onPostExecute(Void v) {
            // Reset the default alarm ringtone if it was just removed.
            if (mRemoveUri.equals(DataModel.getDataModel().getDefaultAlarmRingtoneUri())) {
                DataModel.getDataModel().setDefaultAlarmRingtoneUri(mSystemDefaultRingtoneUri);
            }

            // Reset the timer ringtone if it was just removed.
            if (mRemoveUri.equals(DataModel.getDataModel().getTimerRingtoneUri())) {
                final Uri timerRingtoneUri = DataModel.getDataModel().getDefaultTimerRingtoneUri();
                DataModel.getDataModel().setTimerRingtoneUri(timerRingtoneUri);
            }

            // Remove the corresponding custom ringtone.
            DataModel.getDataModel().removeCustomRingtone(mRemoveUri);

            // Find the ringtone to be removed from the adapter.
            final RingtoneHolder toRemove = getRingtoneHolder(mRemoveUri);
            if (toRemove == null) {
                return;
            }

            // If the ringtone to remove is also the selected ringtone, adjust the selection.
            if (toRemove.isSelected()) {
                stopPlayingRingtone(toRemove, false);
                mSelectedRingtoneUris.remove(mRemoveUri);

                if (mSelectedRingtoneUris.isEmpty()) {
                    final RingtoneHolder defaultRingtone = getRingtoneHolder(mDefaultRingtoneUri);
                    if (defaultRingtone != null) {
                        defaultRingtone.setSelected(true);
                        mSelectedRingtoneUris.add(defaultRingtone.getUri());
                        defaultRingtone.notifyItemChanged();
                    }
                }

                syncSelectedRingtoneUri();
            }

            // Remove the ringtone from the adapter.
            mRingtoneAdapter.removeItem(toRemove);
        }
    }
}
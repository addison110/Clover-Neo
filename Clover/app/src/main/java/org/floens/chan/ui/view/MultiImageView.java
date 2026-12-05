/*
 * Clover - 4chan browser https://github.com/Floens/Clover/
 * Copyright (C) 2014  Floens
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.floens.chan.ui.view;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import androidx.annotation.OptIn;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleObserver;
import androidx.lifecycle.OnLifecycleEvent;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

import com.android.volley.VolleyError;
import com.android.volley.toolbox.ImageLoader;
import com.android.volley.toolbox.ImageLoader.ImageContainer;
import com.davemorrissey.labs.subscaleview.ImageSource;

import org.floens.chan.R;
import org.floens.chan.core.cache.FileCache;
import org.floens.chan.core.cache.FileCacheDownloader;
import org.floens.chan.core.cache.FileCacheListener;
import org.floens.chan.core.cache.FileCacheProvider;
import org.floens.chan.core.model.PostImage;
import org.floens.chan.core.settings.ChanSettings;
import org.floens.chan.core.site.archive.Archive;
import org.floens.chan.core.site.archive.ArchiveMedia;
import org.floens.chan.ui.activity.StartActivity;
import org.floens.chan.utils.AndroidUtils;
import org.floens.chan.utils.Logger;

import java.io.File;
import java.io.IOException;

import javax.inject.Inject;

import pl.droidsonroids.gif.GifDrawable;
import pl.droidsonroids.gif.GifImageView;

import static org.floens.chan.Chan.inject;
import static org.floens.chan.utils.AndroidUtils.dp;

public class MultiImageView extends FrameLayout implements View.OnClickListener, LifecycleObserver, Player.Listener {
    public enum Mode {
        UNLOADED, LOWRES, BIGIMAGE, GIF, MOVIE, OTHER
    }

    private static final String TAG = "MultiImageView";
    //for checkstyle to not be dumb about local final vars
    private static final int BACKGROUND_COLOR = Color.argb(255, 211, 217, 241);

    @Inject
    FileCache fileCache;

    @Inject
    ImageLoader imageLoader;

    private ImageView playView;

    private PostImage postImage;
    private Callback callback;
    private Mode mode = Mode.UNLOADED;

    private boolean hasContent = false;
    private ImageContainer thumbnailRequest;
    private FileCacheDownloader bigImageRequest;
    private FileCacheDownloader gifRequest;
    private FileCacheDownloader videoRequest;

    private VideoView videoView;
    private PlayerView exoVideoView;
    // Whether the controls were shown for this video's first frame
    private boolean shownControlsAtStart;
    private TextView seekFeedback;
    private boolean videoError = false;
    private MediaPlayer mediaPlayer;
    private ExoPlayer exoPlayer;

    private boolean backgroundToggle;

    public MultiImageView(Context context) {
        this(context, null);
    }

    public MultiImageView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public MultiImageView(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);

        inject(this);

        setOnClickListener(this);

        playView = new ImageView(getContext());
        playView.setVisibility(View.GONE);
        playView.setImageResource(R.drawable.ic_play_circle_outline_white_48dp);
        addView(playView, new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));
    }

    public void bindPostImage(PostImage postImage, Callback callback) {
        this.postImage = postImage;
        this.callback = callback;

        playView.setVisibility(postImage.type == PostImage.Type.MOVIE ? View.VISIBLE : View.GONE);
    }

    public PostImage getPostImage() {
        return postImage;
    }

    public void setMode(final Mode newMode, boolean center) {
        if (this.mode != newMode) {
//            Logger.test("Changing mode from " + this.mode + " to " + newMode + " for " + postImage.thumbnailUrl);
            this.mode = newMode;

            AndroidUtils.waitForMeasure(this, new AndroidUtils.OnMeasuredCallback() {
                @Override
                public boolean onMeasured(View view) {
                    switch (newMode) {
                        case LOWRES:
                            setThumbnail(postImage.getThumbnailUrl().toString(), center);
                            break;
                        case BIGIMAGE:
                            setBigImage(postImage.imageUrl.toString());
                            break;
                        case GIF:
                            setGif(postImage.imageUrl.toString());
                            break;
                        case MOVIE:
                            setVideo(postImage.imageUrl.toString());
                            break;
                        case OTHER:
                            setOther(postImage.imageUrl.toString());
                            break;
                    }
                    return true;
                }
            });
        }
    }

    public Mode getMode() {
        return mode;
    }

    public void setCallback(Callback callback) {
        this.callback = callback;
    }

    public CustomScaleImageView findScaleImageView() {
        CustomScaleImageView bigImage = null;
        for (int i = 0; i < getChildCount(); i++) {
            if (getChildAt(i) instanceof CustomScaleImageView) {
                bigImage = (CustomScaleImageView) getChildAt(i);
            }
        }
        return bigImage;
    }

    public GifImageView findGifImageView() {
        GifImageView gif = null;
        for (int i = 0; i < getChildCount(); i++) {
            if (getChildAt(i) instanceof GifImageView) {
                gif = (GifImageView) getChildAt(i);
            }
        }
        return gif;
    }

    @OnLifecycleEvent(Lifecycle.Event.ON_PAUSE)
    private void pauseVideo() {
        if (exoPlayer != null) {
            exoPlayer.setPlayWhenReady(false);
        } else if (videoView != null) {
            videoView.pause();
        }
    }

    public void setVolume(boolean muted) {
        final float volume = muted ? 0f : 1f;
        if (exoPlayer != null) {
            exoPlayer.setVolume(volume);
        } else if (mediaPlayer != null) {
            mediaPlayer.setVolume(volume, volume);
        }
    }

    @Override
    public void onClick(View v) {
        callback.onTap(this);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ((StartActivity) getContext()).getLifecycle().addObserver(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        ((StartActivity) getContext()).getLifecycle().removeObserver(this);
        cancelLoad();
    }

    private void setThumbnail(String thumbnailUrl, boolean center) {
        if (getWidth() == 0 || getHeight() == 0) {
            Logger.e(TAG, "getWidth() or getHeight() returned 0, not loading");
            return;
        }

        if (thumbnailRequest != null) {
            return;
        }

        // Also use volley for the thumbnails
        thumbnailRequest = imageLoader.get(thumbnailUrl, new ImageLoader.ImageListener() {
            @Override
            public void onErrorResponse(VolleyError error) {
                thumbnailRequest = null;
                if (center) {
                    onError(error);
                }
            }

            @Override
            public void onResponse(ImageContainer response, boolean isImmediate) {
                thumbnailRequest = null;
                if (response.getBitmap() != null && (!hasContent || mode == Mode.LOWRES)) {
                    ImageView thumbnail = new ImageView(getContext());
                    thumbnail.setImageBitmap(response.getBitmap());

                    onModeLoaded(Mode.LOWRES, thumbnail);
                }
            }
        }, getWidth(), getHeight());

        if (thumbnailRequest.getBitmap() != null) {
            // Request was immediate and thumbnailRequest was first set to null in onResponse, and then set to the container
            // when the method returned
            // Still set it to null here
            thumbnailRequest = null;
        }
    }

    private void setBigImage(String imageUrl) {
        if (getWidth() == 0 || getHeight() == 0) {
            Logger.e(TAG, "getWidth() or getHeight() returned 0, not loading big image");
            return;
        }

        if (bigImageRequest != null) {
            return;
        }

        callback.showProgress(this, true);
        bigImageRequest = fileCache.downloadFile(imageUrl, new FileCacheListener() {
            @Override
            public void onProgress(long downloaded, long total) {
                callback.onProgress(MultiImageView.this, downloaded, total);
            }

            @Override
            public void onSuccess(File file) {
                setBigImageFile(file);
            }

            @Override
            public void onFail(boolean notFound) {
                if (ArchiveMedia.isChecked(imageUrl)) {
                    onArchiveCheckError(imageUrl);
                } else if (notFound) {
                    onNotFoundError();
                } else {
                    onError(new Exception());
                }
            }

            @Override
            public void onCancel() {
            }

            @Override
            public void onEnd() {
                bigImageRequest = null;
                callback.showProgress(MultiImageView.this, false);
            }
        });
    }

    private void setBigImageFile(File file) {
        setBitImageFileInternal(file, true, Mode.BIGIMAGE);
    }

    private void setGif(String gifUrl) {
        if (getWidth() == 0 || getHeight() == 0) {
            Logger.e(TAG, "getWidth() or getHeight() returned 0, not loading");
            return;
        }

        if (gifRequest != null) {
            return;
        }

        callback.showProgress(this, true);
        gifRequest = fileCache.downloadFile(gifUrl, new FileCacheListener() {
            @Override
            public void onProgress(long downloaded, long total) {
                callback.onProgress(MultiImageView.this, downloaded, total);
            }

            @Override
            public void onSuccess(File file) {
                if (!hasContent || mode == Mode.GIF) {
                    setGifFile(file);
                }
            }

            @Override
            public void onFail(boolean notFound) {
                if (ArchiveMedia.isChecked(gifUrl)) {
                    onArchiveCheckError(gifUrl);
                } else if (notFound) {
                    onNotFoundError();
                } else {
                    onError(new Exception());
                }
            }

            @Override
            public void onCancel() {
            }

            @Override
            public void onEnd() {
                gifRequest = null;
                callback.showProgress(MultiImageView.this, false);
            }
        });
    }

    private void setGifFile(File file) {
        GifDrawable drawable;
        try {
            drawable = new GifDrawable(file.getAbsolutePath());

            // For single frame gifs, use the scaling image instead
            // The region decoder doesn't work for gifs, so we unfortunately
            // have to use the more memory intensive non tiling mode.
            if (drawable.getNumberOfFrames() == 1) {
                drawable.recycle();
                setBitImageFileInternal(file, false, Mode.GIF);
                return;
            }
        } catch (IOException e) {
            e.printStackTrace();
            onError(new Exception());
            return;
        } catch (OutOfMemoryError e) {
            Runtime.getRuntime().gc();
            e.printStackTrace();
            onOutOfMemoryError();
            return;
        }

        GifImageView view = new GifImageView(getContext());
        view.setImageDrawable(drawable);
        onModeLoaded(Mode.GIF, view);
    }

    private void setVideo(String videoUrl) {
        if (videoRequest != null) {
            return;
        }

        callback.showProgress(this, true);
        videoRequest = fileCache.downloadFile(videoUrl, new FileCacheListener() {
            @Override
            public void onProgress(long downloaded, long total) {
                callback.onProgress(MultiImageView.this, downloaded, total);
            }

            @Override
            public void onSuccess(File file) {
                if (!hasContent || mode == Mode.MOVIE) {
                    setVideoFile(file);
                }
            }

            @Override
            public void onFail(boolean notFound) {
                if (ArchiveMedia.isChecked(videoUrl)) {
                    onArchiveCheckError(videoUrl);
                } else if (notFound) {
                    onNotFoundError();
                } else {
                    onError(new Exception());
                }
            }

            @Override
            public void onCancel() {
            }

            @Override
            public void onEnd() {
                videoRequest = null;
                callback.showProgress(MultiImageView.this, false);
            }
        });
    }

    private void setOther(String fileUrl) {
        Toast.makeText(getContext(), R.string.file_not_viewable, Toast.LENGTH_LONG).show();
    }

    private void setVideoFile(final File file) {
        if (ChanSettings.videoOpenExternal.get()) {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(FileCacheProvider.getUriForFile(file), "video/*");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

            AndroidUtils.openIntent(intent);

            onModeLoaded(Mode.MOVIE, videoView);
        } else if (ChanSettings.videoUseExoplayer.get()) {
            exoVideoView = createPlayerView();
            shownControlsAtStart = false;
            int seekIncrement = ChanSettings.videoSeekIncrement.get();
            exoPlayer = new ExoPlayer.Builder(getContext())
                    .setSeekBackIncrementMs(seekIncrement)
                    .setSeekForwardIncrementMs(seekIncrement)
                    .build();
            exoVideoView.setPlayer(exoPlayer);

            exoPlayer.setRepeatMode(ChanSettings.videoAutoLoop.get() ?
                    Player.REPEAT_MODE_ALL : Player.REPEAT_MODE_OFF);

            exoPlayer.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)));
            exoPlayer.addListener(this);
            exoPlayer.prepare();

            addView(exoVideoView);
            exoPlayer.setPlayWhenReady(true);
            onModeLoaded(Mode.MOVIE, exoVideoView);
            callback.onVideoLoaded(this);
        } else {
            Context proxyContext = new NoMusicServiceCommandContext(getContext());

            videoView = new VideoView(proxyContext);
            videoView.setZOrderOnTop(true);
            videoView.setMediaController(new MediaController(getContext()));

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                videoView.setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE);
            }

            addView(videoView, 0, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));

            videoView.setOnPreparedListener(mp -> {
                mediaPlayer = mp;
                mp.setLooping(ChanSettings.videoAutoLoop.get());
                mp.setVolume(0f, 0f);
                onModeLoaded(Mode.MOVIE, videoView);
                callback.onVideoLoaded(this);
                if (hasMediaPlayerAudioTracks(mp)) {
                    callback.onAudioLoaded(this);
                }
            });

            videoView.setOnErrorListener((mp, what, extra) -> {
                onVideoError();

                return true;
            });

            videoView.setVideoPath(file.getAbsolutePath());

            try {
                videoView.start();
            } catch (IllegalStateException e) {
                Logger.e(TAG, "Video view start error", e);
                onVideoError();
            }
        }
    }

    // Setting up the controls is unstable API in Media3
    @OptIn(markerClass = UnstableApi.class)
    private PlayerView createPlayerView() {
        PlayerView view;
        if ("bottom".equals(ChanSettings.videoControlsPosition.get())) {
            view = (PlayerView) LayoutInflater.from(getContext())
                    .inflate(R.layout.video_player_bottom, this, false);
            // Media3's animation slides the parts of its own layout separately
            view.setControllerAnimationEnabled(false);
        } else {
            view = new PlayerView(getContext());
        }

        boolean alwaysShow = ChanSettings.videoControlsAlwaysShow.get();
        view.setControllerAutoShow(alwaysShow || ChanSettings.videoControlsAutoShow.get());
        view.setControllerShowTimeoutMs(controlsTimeout());
        // Taps don't hide controls that are always shown
        view.setControllerHideOnTouch(!alwaysShow);
        if (alwaysShow) {
            fitVideoAboveControls(view);
            // The video no longer covers the middle of the page, where the play icon is
            playView.setVisibility(View.GONE);
        }
        boolean seekButtons = ChanSettings.videoSeekButtons.get();
        view.setShowRewindButton(seekButtons);
        view.setShowFastForwardButton(seekButtons);
        // There is only one video, there's nothing to skip to
        view.setShowPreviousButton(false);
        view.setShowNextButton(false);

        if (ChanSettings.videoDoubleTapSeek.get()) {
            setupDoubleTapSeek(view);
        }
        return view;
    }

    // Controls that are always shown would always cover the bottom of the video, so the video is
    // fitted into the space above the seek bar and the bar under it instead. The controls are only
    // laid out once they first show, the space is updated whenever their layout changes.
    private void fitVideoAboveControls(PlayerView view) {
        View controller = view.findViewById(androidx.media3.ui.R.id.exo_controller);
        if (controller == null) {
            return;
        }
        controller.addOnLayoutChangeListener((v, left, top, right, bottom,
                                              oldLeft, oldTop, oldRight, oldBottom) -> {
            int covered = 0;
            for (int id : new int[]{androidx.media3.ui.R.id.exo_bottom_bar,
                    androidx.media3.ui.R.id.exo_progress}) {
                View part = controller.findViewById(id);
                if (part != null && part.getVisibility() == View.VISIBLE && part.getHeight() > 0) {
                    covered = Math.max(covered, controller.getHeight() - topIn(controller, part));
                }
            }
            // Requesting a layout from inside a layout pass is ignored, post it
            int margin = covered;
            view.post(() -> setBottomMargin(view, margin));
        });
    }

    private static int topIn(View ancestor, View view) {
        int top = 0;
        while (view != ancestor && view != null) {
            top += view.getTop();
            view = view.getParent() instanceof View ? (View) view.getParent() : null;
        }
        return top;
    }

    private static void setBottomMargin(PlayerView view, int margin) {
        for (int id : new int[]{androidx.media3.ui.R.id.exo_content_frame,
                androidx.media3.ui.R.id.exo_subtitles}) {
            View child = view.findViewById(id);
            if (child == null) {
                continue;
            }
            LayoutParams params = (LayoutParams) child.getLayoutParams();
            if (params.bottomMargin != margin) {
                params.bottomMargin = margin;
                child.setLayoutParams(params);
            }
            // A centered child is moved up by its whole bottom margin, instead of being centered
            // in the space left above it. Move it back down by half.
            if ((params.gravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.CENTER_VERTICAL) {
                child.setTranslationY(margin / 2f);
            }
        }
    }

    // Double-tapping the left half skips back, the right half forward. A single tap still shows or
    // hides the controls, it waits a moment to know it isn't a double tap.
    // The gesture detector calls performClick for the single tap.
    @SuppressLint("ClickableViewAccessibility")
    @OptIn(markerClass = UnstableApi.class)
    private void setupDoubleTapSeek(PlayerView view) {
        GestureDetector detector = new GestureDetector(getContext(),
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDown(MotionEvent e) {
                        return true;
                    }

                    @Override
                    public boolean onSingleTapConfirmed(MotionEvent e) {
                        // Shows or hides the controls
                        view.performClick();
                        return true;
                    }

                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        Player player = view.getPlayer();
                        if (player == null) {
                            return false;
                        }
                        boolean back = e.getX() < view.getWidth() / 2f;
                        if (back) {
                            player.seekBack();
                        } else {
                            player.seekForward();
                        }
                        Logger.i(TAG, back ? "Double tap, skipped back" : "Double tap, skipped forward");
                        showSeekFeedback(view, back);
                        return true;
                    }
                });
        view.setOnTouchListener((v, event) -> detector.onTouchEvent(event));
    }

    @OptIn(markerClass = UnstableApi.class)
    private void showSeekFeedback(PlayerView view, boolean back) {
        FrameLayout overlay = view.getOverlayFrameLayout();
        if (overlay == null) {
            return;
        }
        if (seekFeedback == null || seekFeedback.getParent() != overlay) {
            seekFeedback = new TextView(getContext());
            seekFeedback.setTextColor(0xffffffff);
            seekFeedback.setTextSize(16);
            seekFeedback.setBackgroundColor(0x99000000);
            seekFeedback.setPadding(dp(12), dp(6), dp(12), dp(6));
            overlay.addView(seekFeedback, new FrameLayout.LayoutParams(
                    LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        }

        int seconds = ChanSettings.videoSeekIncrement.get() / 1000;
        seekFeedback.setText(getContext().getString(
                back ? R.string.video_skipped_back : R.string.video_skipped_forward, seconds));
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) seekFeedback.getLayoutParams();
        params.gravity = Gravity.CENTER_VERTICAL | (back ? Gravity.START : Gravity.END);
        params.setMarginStart(dp(32));
        params.setMarginEnd(dp(32));
        seekFeedback.setLayoutParams(params);

        seekFeedback.animate().cancel();
        seekFeedback.setAlpha(1f);
        seekFeedback.animate().alpha(0f).setStartDelay(500).setDuration(300).start();
    }

    // Keep the controls up while the video is paused, hide them again after the timeout once it
    // plays. PlayerView only does this itself when the controls show as a video starts.
    @Override
    @OptIn(markerClass = UnstableApi.class)
    public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
        if (exoVideoView == null) {
            return;
        }
        if (playWhenReady) {
            exoVideoView.setControllerShowTimeoutMs(controlsTimeout());
        } else {
            exoVideoView.setControllerShowTimeoutMs(0);
            exoVideoView.showController();
        }
    }

    // Show the controls when the first frame is on screen, instead of relying on PlayerView's own
    // auto show while the video was still loading, which a page swiped to could miss. Their
    // timeout then counts from the first frame. Looping videos render a first frame every loop,
    // only the first one shows them.
    @Override
    @OptIn(markerClass = UnstableApi.class)
    public void onRenderedFirstFrame() {
        if (exoVideoView == null || shownControlsAtStart) {
            return;
        }
        shownControlsAtStart = true;
        if (exoPlayer.getPlayWhenReady()) {
            exoVideoView.setControllerShowTimeoutMs(controlsTimeout());
        }
        if (ChanSettings.videoControlsAlwaysShow.get() || ChanSettings.videoControlsAutoShow.get()) {
            exoVideoView.showController();
        }
    }

    // Controls that are always shown never hide, a timeout of 0 keeps them up
    private int controlsTimeout() {
        return ChanSettings.videoControlsAlwaysShow.get() ? 0 : ChanSettings.videoControlsTimeout.get();
    }

    @Override
    public void onTracksChanged(Tracks tracks) {
        if (tracks.containsType(C.TRACK_TYPE_AUDIO)) {
            callback.onAudioLoaded(this);
        }
    }

    private boolean hasMediaPlayerAudioTracks(MediaPlayer mediaPlayer) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
                for (MediaPlayer.TrackInfo trackInfo : mediaPlayer.getTrackInfo()) {
                    if (trackInfo.getTrackType() == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO) {
                        return true;
                    }
                }

                return false;
            } else {
                // It'll just show the icon without doing anything. Remove when 4.0 is dropped.
                return true;
            }
        } catch (RuntimeException e) {
            // getTrackInfo() raises an IllegalStateException on some devices.
            // Samsung even throws a RuntimeException.
            // Return a default value.
            return true;
        }
    }

    private void onVideoError() {
        if (!videoError) {
            videoError = true;
            callback.onVideoError(this);
        }
    }

    private void cleanupVideo(VideoView videoView) {
        videoView.stopPlayback();
        mediaPlayer = null;
    }

    private void cleanupVideo(PlayerView videoView) {
        videoView.getPlayer().release();
    }

    public void toggleTransparency() {
        CustomScaleImageView imageView = findScaleImageView();
        GifImageView gifView = findGifImageView();
        if (imageView == null && gifView == null) return;
        boolean isImage = imageView != null && gifView == null;
        int backgroundColor = backgroundToggle ? Color.TRANSPARENT : BACKGROUND_COLOR;
        if (isImage) {
            imageView.setTileBackgroundColor(backgroundColor);
        } else {
            gifView.getDrawable().setColorFilter(backgroundColor, PorterDuff.Mode.DST_OVER);
        }
        backgroundToggle = !backgroundToggle;
    }

    private void setBitImageFileInternal(File file, boolean tiling, final Mode forMode) {
        final CustomScaleImageView image = new CustomScaleImageView(getContext());
        image.setImage(ImageSource.uri(file.getAbsolutePath()).tiling(tiling));
        image.setOnClickListener(MultiImageView.this);
        addView(image, 0, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        image.setCallback(new CustomScaleImageView.Callback() {
            @Override
            public void onReady() {
                if (!hasContent || mode == forMode) {
                    callback.showProgress(MultiImageView.this, false);
                    onModeLoaded(Mode.BIGIMAGE, image);
                }
            }

            @Override
            public void onError(boolean wasInitial) {
                onBigImageError(wasInitial);
            }
        });
    }

    private void onError(Exception e) {
        String message = getContext().getString(R.string.image_preview_failed);
        String extra = e.getMessage() == null ? "" : ": " + e.getMessage();
        Toast.makeText(getContext(), message + extra, Toast.LENGTH_SHORT).show();
        callback.showProgress(this, false);
    }

    private void onArchiveCheckError(String url) {
        callback.showProgress(this, false);
        Archive archive = ArchiveMedia.archiveFor(url);
        String name = archive != null ? archive.name : ArchiveMedia.archiveHost(url);
        Toast.makeText(getContext(), getContext().getString(R.string.archive_media_check_image, name),
                Toast.LENGTH_LONG).show();
    }

    private void onNotFoundError() {
        callback.showProgress(this, false);
        Toast.makeText(getContext(), R.string.image_not_found, Toast.LENGTH_SHORT).show();
    }

    private void onOutOfMemoryError() {
        Toast.makeText(getContext(), R.string.image_preview_failed_oom, Toast.LENGTH_SHORT).show();
        callback.showProgress(this, false);
    }

    private void onBigImageError(boolean wasInitial) {
        if (wasInitial) {
            Toast.makeText(getContext(), R.string.image_failed_big_image, Toast.LENGTH_SHORT).show();
            callback.showProgress(this, false);
        }
    }

    private void cancelLoad() {
        if (thumbnailRequest != null) {
            thumbnailRequest.cancelRequest();
            thumbnailRequest = null;
        }
        if (bigImageRequest != null) {
            bigImageRequest.cancel();
            bigImageRequest = null;
        }
        if (gifRequest != null) {
            gifRequest.cancel();
            gifRequest = null;
        }
        if (videoRequest != null) {
            videoRequest.cancel();
            videoRequest = null;
        }
        if (exoPlayer != null) {
            // ExoPlayer will keep loading resources if we don't release it here.
            exoPlayer.release();
            exoPlayer = null;
        }
    }

    private void onModeLoaded(Mode mode, View view) {
        if (view != null) {
            // Remove all other views
            boolean alreadyAttached = false;
            for (int i = getChildCount() - 1; i >= 0; i--) {
                View child = getChildAt(i);
                if (child != playView) {
                    if (child != view) {
                        if (child instanceof VideoView) {
                            cleanupVideo((VideoView) child);
                        } else if (child instanceof PlayerView) {
                            cleanupVideo((PlayerView) child);
                        }

                        removeViewAt(i);
                    } else {
                        alreadyAttached = true;
                    }
                }
            }

            if (!alreadyAttached) {
                addView(view, 0, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            }
        }

        hasContent = true;
        callback.onModeLoaded(this, mode);
    }

    @Override
    protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
        if (child instanceof GifImageView) {
            GifImageView gif = (GifImageView) child;
            if (gif.getDrawable() instanceof GifDrawable) {
                GifDrawable drawable = (GifDrawable) gif.getDrawable();
                if (drawable.getFrameByteCount() > 100 * 1024 * 1024) { //max size from RecordingCanvas
                    onError(new Exception("Uncompressed GIF too large (>100MB)"));
                    return false;
                }
            }
        }
        return super.drawChild(canvas, child, drawingTime);
    }

    public interface Callback {
        void onTap(MultiImageView multiImageView);

        void showProgress(MultiImageView multiImageView, boolean progress);

        void onProgress(MultiImageView multiImageView, long current, long total);

        void onVideoError(MultiImageView multiImageView);

        void onVideoLoaded(MultiImageView multiImageView);

        void onModeLoaded(MultiImageView multiImageView, Mode mode);

        void onAudioLoaded(MultiImageView multiImageView);
    }

    public static class NoMusicServiceCommandContext extends ContextWrapper {
        public NoMusicServiceCommandContext(Context base) {
            super(base);
        }

        @Override
        public void sendBroadcast(Intent intent) {
            // Only allow broadcasts when it's not a music service command
            // Prevents pause intents from broadcasting
            if (!"com.android.music.musicservicecommand".equals(intent.getAction())) {
                super.sendBroadcast(intent);
            }
        }
    }
}

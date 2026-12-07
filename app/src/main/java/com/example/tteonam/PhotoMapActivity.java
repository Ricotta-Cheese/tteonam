package com.example.tteonam;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.Toast;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.transition.Transition;
import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.FirebaseProvider;
import com.example.tteonam.data.JpegEncoder;
import com.example.tteonam.data.TripRepository;
import com.example.tteonam.databinding.ActivityPhotoMapBinding;
import com.example.tteonam.databinding.ItemMapPhotoBinding;
import com.example.tteonam.util.TnLog;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.android.gms.maps.CameraUpdateFactory;
import com.google.android.gms.maps.GoogleMap;
import com.google.android.gms.maps.SupportMapFragment;
import com.google.android.gms.maps.model.BitmapDescriptorFactory;
import com.google.android.gms.maps.model.Dash;
import com.google.android.gms.maps.model.Gap;
import com.google.android.gms.maps.model.LatLng;
import com.google.android.gms.maps.model.LatLngBounds;
import com.google.android.gms.maps.model.Marker;
import com.google.android.gms.maps.model.MarkerOptions;
import com.google.android.gms.maps.model.PatternItem;
import com.google.android.gms.maps.model.Polyline;
import com.google.android.gms.maps.model.PolylineOptions;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.Filter;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.GeoPoint;
import com.google.firebase.firestore.Query;
import com.google.firebase.storage.FirebaseStorage;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

// 06 사진 지도: 가장 최근 여행(팀 결정)의 사진을 찍은 위치에 썸네일 마커
//   같은 장소 사진은 마커 하나로 묶고 장수 표시, 멤버별로 찍은 순서대로 점선 경로
//   일차·멤버 필터, 마커 누르면 장소 카드(날짜·사진 수·찍은 사람·썸네일), 내 위치로 이동
public class PhotoMapActivity extends AuthenticatedActivity {
    private static final int PAGE_SIZE = 300;                // TODO: 사진이 더 많으면 startAfter로 이어 받기
    private static final long DAY_MS = 24L * 60 * 60 * 1000;
    private static final int MAX_DAYS = 30;                  // 일차 칩 최대 개수 (기간이 이상하게 길 때 대비)
    private static final float PLACE_ZOOM = 15f;

    // 멤버별 경로 색 (멤버 순서대로 돌려 씀)
    private static final int[] ROUTE_COLORS = {
            Color.parseColor("#E2603D"), Color.parseColor("#3E7CB1"), Color.parseColor("#4E8A6A"),
            Color.parseColor("#8E5BB5"), Color.parseColor("#B9A88F"), Color.parseColor("#1F2B27")
    };

    private ActivityPhotoMapBinding binding;

    private FirebaseFirestore fireStore;
    private FirebaseStorage firebaseStorage;
    private TripRepository tripRepository;
    private FusedLocationProviderClient fusedLocationClient;
    private String uid;

    @Nullable
    private GoogleMap map;
    @Nullable
    private TripRepository.TripInfo trip;

    // 서버에서 받은 사진 중 위치가 있는 것 (찍은 순서)
    private final List<MapPhoto> photos = new ArrayList<>();
    private boolean photosLoaded = false;

    private final Map<String, String> memberNames = new LinkedHashMap<>();   // uid -> 닉네임 (참여 순서)
    private final Map<String, byte[]> thumbCache = new HashMap<>();          // photoId -> thumb.jpg

    // 필터 (0 = 전체 / null = 모두)
    private int selectedDay = 0;
    @Nullable
    private String selectedMember = null;

    // 지도에 그린 것 (다시 그릴 때 지움)
    private final List<Marker> markers = new ArrayList<>();
    private final List<Polyline> routes = new ArrayList<>();
    private int renderSeq = 0;   // 다시 그린 뒤 늦게 도착한 썸네일은 버리기 위한 번호

    private PlacePhotoAdapter placePhotoAdapter;
    private SimpleDateFormat dateFormat;

    private final ActivityResultLauncher<String> locationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    moveToMyLocation();
                } else {
                    Toast.makeText(this, "위치 권한이 있어야 내 위치를 볼 수 있어요", Toast.LENGTH_SHORT).show();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isRedirectingToLogin()) {   // 로그인 안 돼 있으면 LoginActivity로 이동
            return;
        }

        WindowCompat.enableEdgeToEdge(getWindow());
        binding = ActivityPhotoMapBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        fireStore = FirebaseProvider.get(this).getFirestore();
        firebaseStorage = FirebaseProvider.get(this).getStorage();
        tripRepository = new TripRepository(this);
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this);
        FirebaseUser user = FirebaseProvider.get(this).getAuth().getCurrentUser();
        uid = (user != null) ? user.getUid() : null;

        setPlaceCard();
        setListeners();

        SupportMapFragment mapFragment = (SupportMapFragment) getSupportFragmentManager().findFragmentById(R.id.map);
        if (mapFragment != null) mapFragment.getMapAsync(this::onMapReady);

        loadTrip();
    }

    // ───────────────────────── init ─────────────────────────

    private void setListeners() {
        binding.backButton.setOnClickListener(v -> finish());
        binding.myLocationButton.setOnClickListener(v -> {
            if (hasLocationPermission()) {
                moveToMyLocation();
            } else {
                locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION);
            }
        });
    }

    private void setPlaceCard() {
        placePhotoAdapter = new PlacePhotoAdapter();
        binding.placePhotoList.setAdapter(placePhotoAdapter);
    }

    private void onMapReady(@NonNull GoogleMap googleMap) {
        map = googleMap;
        map.getUiSettings().setMapToolbarEnabled(false);
        map.getUiSettings().setMyLocationButtonEnabled(false);   // 기본 버튼 대신 myLocationButton 사용
        map.setOnMarkerClickListener(marker -> {
            Object tag = marker.getTag();
            if (tag instanceof Place) showPlaceCard((Place) tag);
            return true;   // true: 기본 동작(말풍선) 막기
        });
        map.setOnMapClickListener(latLng -> binding.placeCard.setVisibility(View.GONE));

        if (hasLocationPermission()) enableMyLocationDot();
        TnLog.d(TnLog.ALBUM, "map ready");
        render();
    }

    // ───────────────────────── load ─────────────────────────

    // 가장 최근 여행 (기기에 저장된 현재 여행 → 없으면 최근 참여)
    private void loadTrip() {
        if (uid == null) {
            finish();
            return;
        }
        tripRepository.loadCurrentTrip()
                .addOnSuccessListener(this, info -> {
                    if (info == null) {
                        Toast.makeText(this, "참여한 여행이 없어요", Toast.LENGTH_SHORT).show();
                        finish();
                        return;
                    }
                    trip = info;
                    dateFormat = new SimpleDateFormat("M월 d일", Locale.KOREA);
                    dateFormat.setTimeZone(TimeZone.getTimeZone(info.timeZone));
                    binding.titleText.setText(info.name);
                    setDayChips();
                    loadMembers();
                    loadPhotos();
                })
                .addOnFailureListener(this, e -> {
                    TnLog.d(TnLog.ALBUM, "지도: 여행 불러오기 실패", e);
                    Toast.makeText(this, "여행 정보를 불러오지 못했어요", Toast.LENGTH_SHORT).show();
                    finish();
                });
    }

    private void loadMembers() {
        tripRepository.loadMembers(trip.tripId)
                .addOnSuccessListener(this, members -> {
                    memberNames.clear();
                    for (TripRepository.MemberInfo member : members) {
                        memberNames.put(member.uid, member.displayName);
                    }
                    setMemberChips();
                    render();   // 경로 색 순서가 멤버 순서라서 다시 그림
                })
                .addOnFailureListener(this, e -> TnLog.d(TnLog.ALBUM, "지도: 멤버 불러오기 실패", e));
    }

    // 앨범 '전체'와 같은 조건: 그룹 공유 사진 + 내 사진(나만 보기 포함), 업로드 완료만
    private void loadPhotos() {
        fireStore.collection("trips").document(trip.tripId).collection("photos")
                .where(Filter.or(
                        Filter.equalTo("visibility", PhotoDocument.VISIBILITY_GROUP),
                        Filter.equalTo("authorId", uid)
                ))
                .whereEqualTo("status", PhotoDocument.STATUS_READY)
                .orderBy("capturedAt", Query.Direction.DESCENDING)   // 앨범과 같은 인덱스 쓰려고 최신순으로 받고 뒤집음
                .limit(PAGE_SIZE)
                .get()
                .addOnSuccessListener(this, snapshot -> {
                    photos.clear();
                    for (DocumentSnapshot document : snapshot.getDocuments()) {
                        PhotoDocument doc = PhotoDocument.fromSnapshot(document);
                        if (doc == null || doc.getLocation() == null) continue;   // 위치 안 올린 사진은 지도에서 제외
                        photos.add(MapPhoto.from(document.getId(), doc));
                    }
                    Collections.reverse(photos);   // 찍은 순서 (경로 그리기용)
                    photosLoaded = true;
                    TnLog.d(TnLog.ALBUM, "지도 사진: " + photos.size() + "장 (전체 " + snapshot.size() + "장)");
                    render();
                })
                .addOnFailureListener(this, e -> {
                    TnLog.d(TnLog.ALBUM, "지도: 사진 불러오기 실패", e);
                    binding.loading.setVisibility(View.GONE);
                    Toast.makeText(this, "사진을 불러오지 못했어요", Toast.LENGTH_SHORT).show();
                });
    }

    // ───────────────────────── filter ─────────────────────────

    // 여행 시작일 = 1일차 (여행지 시간대 기준 날짜로 계산)
    private int dayIndexOf(long millis) {
        TimeZone zone = TimeZone.getTimeZone(trip.timeZone);
        long day = Math.floorDiv(millis + zone.getOffset(millis), DAY_MS);
        long startDay = Math.floorDiv(trip.startAt + zone.getOffset(trip.startAt), DAY_MS);
        return (int) (day - startDay) + 1;
    }

    private void setDayChips() {
        binding.dayChips.removeAllViews();
        int days = Math.max(1, Math.min(dayIndexOf(trip.endAt), MAX_DAYS));
        addChip(binding.dayChips, "전체", true, v -> onDaySelected(0));
        for (int day = 1; day <= days; day++) {
            final int selected = day;
            addChip(binding.dayChips, day + "일차", false, v -> onDaySelected(selected));
        }
    }

    private void setMemberChips() {
        binding.memberChips.removeAllViews();
        addChip(binding.memberChips, "모두", selectedMember == null, v -> onMemberSelected(null));
        for (Map.Entry<String, String> entry : memberNames.entrySet()) {
            final String memberUid = entry.getKey();
            addChip(binding.memberChips, entry.getValue(), memberUid.equals(selectedMember), v -> onMemberSelected(memberUid));
        }
    }

    private void addChip(ChipGroup group, String text, boolean checked, View.OnClickListener listener) {
        Chip chip = (Chip) getLayoutInflater().inflate(R.layout.item_filter_chip, group, false);
        chip.setId(View.generateViewId());   // ChipGroup 단일 선택은 id로 구분
        chip.setText(text);
        chip.setOnClickListener(listener);
        group.addView(chip);
        if (checked) group.check(chip.getId());
    }

    private void onDaySelected(int day) {
        if (selectedDay == day) return;
        selectedDay = day;
        binding.placeCard.setVisibility(View.GONE);
        render();
    }

    private void onMemberSelected(@Nullable String memberUid) {
        if (memberUid == null ? selectedMember == null : memberUid.equals(selectedMember)) return;
        selectedMember = memberUid;
        binding.placeCard.setVisibility(View.GONE);
        render();
    }

    private List<MapPhoto> filteredPhotos() {
        List<MapPhoto> result = new ArrayList<>();
        for (MapPhoto photo : photos) {
            if (selectedDay != 0 && dayIndexOf(photo.capturedAt) != selectedDay) continue;
            if (selectedMember != null && !selectedMember.equals(photo.authorId)) continue;
            result.add(photo);
        }
        return result;
    }

    // ───────────────────────── render ─────────────────────────

    // 지도와 사진이 둘 다 준비되면 마커·경로를 (다시) 그림
    private void render() {
        if (map == null || trip == null || !photosLoaded) return;
        int seq = ++renderSeq;
        binding.loading.setVisibility(View.GONE);

        for (Marker marker : markers) marker.remove();
        for (Polyline route : routes) route.remove();
        markers.clear();
        routes.clear();

        List<MapPhoto> shown = filteredPhotos();
        binding.titleText.setText(trip.name + " · 사진 " + shown.size() + "장");
        binding.emptyText.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
        if (shown.isEmpty()) return;

        // 마커: 장소마다 하나 (아이콘은 썸네일이 오면 바뀜)
        for (Place place : groupByPlace(shown)) {
            Marker marker = map.addMarker(new MarkerOptions()
                    .position(place.position)
                    .title(place.name)
                    .anchor(0.5f, 0.5f)
                    .icon(BitmapDescriptorFactory.fromBitmap(makeMarkerIcon(null, place.photos.size()))));
            if (marker == null) continue;
            marker.setTag(place);
            markers.add(marker);
            loadMarkerThumbnail(seq, marker, place);
        }

        drawRoutes(shown);
        moveCameraTo(shown);
    }

    // 같은 장소 이름이면 한 묶음, 이름이 없으면 좌표를 약 100m 단위로 반올림해서 묶음
    private List<Place> groupByPlace(List<MapPhoto> shown) {
        Map<String, Place> places = new LinkedHashMap<>();
        for (MapPhoto photo : shown) {
            String key = !photo.placeName.isEmpty()
                    ? "n:" + photo.placeName
                    : String.format(Locale.US, "p:%.3f,%.3f", photo.position.latitude, photo.position.longitude);
            Place place = places.get(key);
            if (place == null) {
                place = new Place(photo.placeName.isEmpty() ? "이름 없는 장소" : photo.placeName, photo.position);
                places.put(key, place);
            }
            place.photos.add(photo);
        }
        return new ArrayList<>(places.values());
    }

    // 멤버별로 찍은 순서대로 점선 연결
    private void drawRoutes(List<MapPhoto> shown) {
        Map<String, List<LatLng>> byAuthor = new LinkedHashMap<>();
        for (MapPhoto photo : shown) {
            List<LatLng> points = byAuthor.get(photo.authorId);
            if (points == null) {
                points = new ArrayList<>();
                byAuthor.put(photo.authorId, points);
            }
            points.add(photo.position);
        }

        List<PatternItem> dashed = Arrays.asList(new Dash(24), new Gap(16));
        List<String> order = new ArrayList<>(memberNames.keySet());
        for (Map.Entry<String, List<LatLng>> entry : byAuthor.entrySet()) {
            if (entry.getValue().size() < 2) continue;
            int index = order.indexOf(entry.getKey());
            int color = ROUTE_COLORS[Math.max(index, 0) % ROUTE_COLORS.length];
            routes.add(map.addPolyline(new PolylineOptions()
                    .addAll(entry.getValue())
                    .color(color)
                    .width(8f)
                    .pattern(dashed)
                    .geodesic(true)));
        }
    }

    private void moveCameraTo(List<MapPhoto> shown) {
        if (shown.size() == 1) {
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(shown.get(0).position, PLACE_ZOOM));
            return;
        }
        LatLngBounds.Builder bounds = new LatLngBounds.Builder();
        for (MapPhoto photo : shown) bounds.include(photo.position);
        int padding = dp(64);
        binding.getRoot().post(() -> {   // 지도 크기가 정해진 뒤에 맞춰야 함
            if (map == null) return;
            try {
                map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(), padding));
            } catch (IllegalStateException e) {   // 아직 지도 크기가 0일 때
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(shown.get(0).position, PLACE_ZOOM - 3));
            }
        });
    }

    // ───────────────────────── marker icon ─────────────────────────

    // 장소의 가장 최근 사진 썸네일로 마커 아이콘 바꾸기
    private void loadMarkerThumbnail(int seq, Marker marker, Place place) {
        MapPhoto cover = place.photos.get(place.photos.size() - 1);
        loadThumbBytes(cover, bytes -> Glide.with(this)
                .asBitmap()
                .load(bytes)
                .override(dp(52))
                .centerCrop()
                .into(new CustomTarget<Bitmap>() {
                    @Override
                    public void onResourceReady(@NonNull Bitmap bitmap, @Nullable Transition<? super Bitmap> transition) {
                        if (seq != renderSeq) return;   // 그 사이 필터가 바뀌어 마커가 지워짐
                        marker.setIcon(BitmapDescriptorFactory.fromBitmap(makeMarkerIcon(bitmap, place.photos.size())));
                    }

                    @Override
                    public void onLoadCleared(@Nullable Drawable placeholder) {
                    }
                }));
    }

    // 둥근 사각형 썸네일 + 흰 테두리 + 오른쪽 위 장수 배지 (2장 이상일 때)
    private Bitmap makeMarkerIcon(@Nullable Bitmap thumb, int count) {
        int size = dp(52);
        int border = dp(3);
        int badge = dp(20);
        int margin = badge / 2;   // 배지가 삐져나갈 자리
        float radius = dp(10);

        Bitmap icon = Bitmap.createBitmap(size + margin, size + margin, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(icon);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        RectF outer = new RectF(0, margin, size, size + margin);
        paint.setColor(Color.WHITE);
        canvas.drawRoundRect(outer, radius, radius, paint);

        RectF inner = new RectF(border, margin + border, size - border, size + margin - border);
        if (thumb != null) {
            BitmapShader shader = new BitmapShader(thumb, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix matrix = new Matrix();   // 썸네일을 안쪽 칸 크기에 맞춤
            matrix.setRectToRect(new RectF(0, 0, thumb.getWidth(), thumb.getHeight()), inner, Matrix.ScaleToFit.FILL);
            shader.setLocalMatrix(matrix);
            paint.setShader(shader);
        } else {
            paint.setColor(ContextCompat.getColor(this, R.color.tn_divider));   // 썸네일 오기 전
        }
        canvas.drawRoundRect(inner, radius - border, radius - border, paint);
        paint.setShader(null);

        if (count > 1) {
            float cx = size + margin - badge / 2f;
            float cy = badge / 2f;
            paint.setColor(ContextCompat.getColor(this, R.color.tn_primary));
            canvas.drawCircle(cx, cy, badge / 2f, paint);
            paint.setColor(Color.WHITE);
            paint.setTextSize(dp(11));
            paint.setFakeBoldText(true);
            paint.setTextAlign(Paint.Align.CENTER);
            String text = count > 99 ? "99+" : String.valueOf(count);
            canvas.drawText(text, cx, cy - (paint.descent() + paint.ascent()) / 2f, paint);
        }
        return icon;
    }

    // ───────────────────────── place card ─────────────────────────

    private void showPlaceCard(Place place) {
        binding.placeNameText.setText(place.name);

        // 날짜 (여러 날이면 첫날 – 마지막 날) · 사진 수 · 찍은 사람
        String first = dateFormat.format(new Date(place.photos.get(0).capturedAt));
        String last = dateFormat.format(new Date(place.photos.get(place.photos.size() - 1).capturedAt));
        String date = first.equals(last) ? first : first + " – " + last;

        Set<String> names = new LinkedHashSet<>();
        for (MapPhoto photo : place.photos) {
            String name = memberNames.get(photo.authorId);
            names.add(name != null ? name : "알 수 없음");   // 그룹을 나간 사람 등
        }
        binding.placeMetaText.setText(date + " · 사진 " + place.photos.size() + "장 · " + TextUtils.join(", ", names));

        binding.seeAllText.setOnClickListener(v -> openPhotoDetail(place.photos, 0));
        placePhotoAdapter.submit(place.photos);
        binding.placePhotoList.scrollToPosition(0);
        binding.placeCard.setVisibility(View.VISIBLE);

        if (map != null) map.animateCamera(CameraUpdateFactory.newLatLng(place.position));
    }

    // 사진 상세: 이 장소 사진을 찍은 순서대로 넘겨 보기
    private void openPhotoDetail(List<MapPhoto> placePhotos, int position) {
        ArrayList<String> ids = new ArrayList<>();
        for (MapPhoto photo : placePhotos) ids.add(photo.photoId);

        Intent intent = new Intent(this, PhotoDetailActivity.class);
        intent.putStringArrayListExtra(PhotoDetailActivity.EXTRA_LIST, ids);
        intent.putExtra(PhotoDetailActivity.EXTRA_POSITION, position);
        intent.putExtra(AlbumActivity.EXTRA_TRIP_ID, trip.tripId);
        startActivity(intent);
    }

    // ───────────────────────── my location ─────────────────────────

    private boolean hasLocationPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressLint("MissingPermission")   // hasLocationPermission()으로 확인한 뒤에만 부름
    private void enableMyLocationDot() {
        if (map != null && hasLocationPermission()) map.setMyLocationEnabled(true);   // 지도에 파란 점
    }

    @SuppressLint("MissingPermission")
    private void moveToMyLocation() {
        if (!hasLocationPermission()) return;
        enableMyLocationDot();
        // 최근에 받은 위치가 있으면 바로, 없으면 새로 받기
        fusedLocationClient.getLastLocation()
                .addOnSuccessListener(this, location -> {
                    if (location != null) {
                        animateTo(location.getLatitude(), location.getLongitude());
                        return;
                    }
                    fusedLocationClient.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
                            .addOnSuccessListener(this, current -> {
                                if (current != null) {
                                    animateTo(current.getLatitude(), current.getLongitude());
                                } else {
                                    Toast.makeText(this, "현재 위치를 찾지 못했어요", Toast.LENGTH_SHORT).show();
                                }
                            });
                })
                .addOnFailureListener(this, e -> TnLog.d(TnLog.ALBUM, "내 위치 받기 실패", e));
    }

    private void animateTo(double lat, double lng) {
        if (map != null) map.animateCamera(CameraUpdateFactory.newLatLngZoom(new LatLng(lat, lng), PLACE_ZOOM));
    }

    // ───────────────────────── thumbnail ─────────────────────────

    private interface OnBytesLoaded {
        void onLoaded(byte[] bytes);
    }

    // thumb.jpg 받기 (한 번 받은 건 캐시)
    private void loadThumbBytes(MapPhoto photo, OnBytesLoaded callback) {
        byte[] cached = thumbCache.get(photo.photoId);
        if (cached != null) {
            callback.onLoaded(cached);
            return;
        }
        if (photo.thumbnailPath == null) return;
        firebaseStorage.getReference(photo.thumbnailPath).getBytes(JpegEncoder.MAX_THUMB_BYTES)
                .addOnSuccessListener(this, bytes -> {
                    thumbCache.put(photo.photoId, bytes);
                    callback.onLoaded(bytes);
                })
                .addOnFailureListener(this, e -> TnLog.d(TnLog.ALBUM, "지도 썸네일 받기 실패: " + photo.photoId, e));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    // ───────────────────────── data ─────────────────────────

    // 위치가 있는 사진 한 장
    private static class MapPhoto {
        private final String photoId;
        private final String authorId;
        private final long capturedAt;
        private final LatLng position;
        private final String placeName;
        @Nullable
        private final String thumbnailPath;

        private MapPhoto(String photoId, String authorId, long capturedAt, LatLng position, String placeName, @Nullable String thumbnailPath) {
            this.photoId = photoId;
            this.authorId = authorId;
            this.capturedAt = capturedAt;
            this.position = position;
            this.placeName = placeName;
            this.thumbnailPath = thumbnailPath;
        }

        private static MapPhoto from(String photoId, PhotoDocument doc) {
            Timestamp at = doc.getCapturedAt();
            GeoPoint point = doc.getLocation();
            String place = doc.getPlaceName() != null ? doc.getPlaceName().trim() : "";
            return new MapPhoto(photoId, doc.getAuthorId(), at != null ? at.toDate().getTime() : 0L,
                    new LatLng(point.getLatitude(), point.getLongitude()), place, doc.getThumbnailPath());
        }
    }

    // 마커 하나 = 장소 하나 (사진은 찍은 순서)
    private static class Place {
        private final String name;
        private final LatLng position;
        private final List<MapPhoto> photos = new ArrayList<>();

        private Place(String name, LatLng position) {
            this.name = name;
            this.position = position;
        }
    }

    // ───────────────────────── place photo recyclerView ─────────────────────────

    private class PlacePhotoViewHolder extends RecyclerView.ViewHolder {
        private final ItemMapPhotoBinding itemBinding;

        PlacePhotoViewHolder(@NonNull ItemMapPhotoBinding itemBinding) {
            super(itemBinding.getRoot());
            this.itemBinding = itemBinding;
        }

        void bind(MapPhoto photo) {
            ImageView view = itemBinding.mapPhotoImage;
            Glide.with(PhotoMapActivity.this).clear(view);
            view.setTag(photo.photoId);
            loadThumbBytes(photo, bytes -> {
                if (!photo.photoId.equals(view.getTag())) return;   // 칸이 다른 사진으로 재사용됨
                Glide.with(PhotoMapActivity.this).load(bytes).centerCrop().into(view);
            });
        }
    }

    private class PlacePhotoAdapter extends RecyclerView.Adapter<PlacePhotoViewHolder> {
        private final List<MapPhoto> items = new ArrayList<>();

        void submit(List<MapPhoto> placePhotos) {
            items.clear();
            items.addAll(placePhotos);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public PlacePhotoViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new PlacePhotoViewHolder(ItemMapPhotoBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull PlacePhotoViewHolder holder, int position) {
            holder.bind(items.get(position));
            holder.itemView.setOnClickListener(v -> openPhotoDetail(items, holder.getBindingAdapterPosition()));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }
}

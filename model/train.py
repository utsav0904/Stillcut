"""Train the patch focus classifier. Run from the project root using model/requirements.txt."""
from pathlib import Path
import cv2
import numpy as np
from skimage import data
from sklearn.neural_network import MLPClassifier
from sklearn.preprocessing import StandardScaler
from sklearn.metrics import roc_auc_score

rng = np.random.default_rng(420)
cv2.setNumThreads(1)
root = Path(data.data_dir)

def features(patch):
    im = patch.astype(np.float64)
    c = im[4:-4, 4:-4]
    f = []
    for d in (1, 2, 4):
        left, right = im[4:-4, 4-d:36-d], im[4:-4, 4+d:36+d]
        top, bottom = im[4-d:36-d, 4:-4], im[4+d:36+d, 4:-4]
        g = np.abs(c-right) + np.abs(c-bottom)
        lap = np.abs(c*4-left-right-top-bottom)
        f.extend([g.mean(), np.sqrt((g*g).mean()), g.max(),
                  lap.mean(), np.sqrt((lap*lap).mean()), lap.max()])
    return np.log1p(f)

def examples(images, count):
    X, Y = [], []
    for file in images:
        src = cv2.imread(str(root/file), 0)
        for _ in range(count):
            size = int(rng.integers(48, 150))
            x,y = (int(rng.integers(0, side-size)) for side in src.shape[::-1])
            tile = cv2.resize(src[y:y+size, x:x+size], (64,64), interpolation=cv2.INTER_AREA)
            if tile.std() < 10:
                continue
            tile = np.clip(tile * rng.uniform(.55,1.25) + rng.uniform(-10,30),0,255).astype('uint8')
            if rng.random() < .5:
                blur = cv2.GaussianBlur(tile, (0,0), rng.uniform(1.35,5))
            else:
                length = int(rng.integers(7, 22)) | 1
                kernel = np.zeros((length,length),dtype='float32')
                mid = length//2
                a = rng.random()*np.pi
                dx,dy = round(np.cos(a)*mid), round(np.sin(a)*mid)
                cv2.line(kernel,(mid-dx,mid-dy),(mid+dx,mid+dy),1)
                blur = cv2.filter2D(tile,-1,kernel/kernel.sum())
            for positive, image in enumerate([blur,tile]):
                noise = rng.normal(0,rng.uniform(0, 3.2),image.shape)
                noisy = np.clip(image+noise,0,255).astype('uint8')
                if rng.random() < .85:
                    noisy = cv2.imdecode(cv2.imencode('.jpg',noisy,[1,int(rng.integers(55,99))])[1],0)
                X.append(features(noisy[12:52,12:52]))
                Y.append(positive)
    return np.array(X), np.array(Y)

X,y = examples(['astronaut.png','camera.png','brick.png','coins.png','grass.png',
                'motorcycle_left.png','ihc.png','page.png','gravel.png','text.png','retina.jpg'], 600)
test,target = examples(['coffee.png','chelsea.png','rocket.jpg','hubble_deep_field.jpg'], 400)
scale = StandardScaler().fit(X)
net = MLPClassifier((16,8), activation='relu', random_state=17, alpha=.03, early_stopping=True,
                    batch_size=128, max_iter=250, n_iter_no_change=20).fit(scale.transform(X),y)
pred = net.predict_proba(scale.transform(test))[:,1]
print(f'Train: {len(y)}. Held out: {len(target)}. ROC AUC: {roc_auc_score(target,pred):.4f}.')
print(f'At 0.75: precision {target[pred>=.75].mean():.3f}, recall {(pred[target==1]>=.75).mean():.3f}')
with open('app/src/main/assets/focus.bin','wb') as file:
    file.write(b'SCF1')
    for vector in [scale.mean_,scale.scale_,*sum(([w.T,b] for w,b in zip(net.coefs_, net.intercepts_)),[])]:
        file.write(np.asarray(vector,dtype='<f4').tobytes())
